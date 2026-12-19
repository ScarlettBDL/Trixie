// Buzón privado: guarda mensajes YA CIFRADOS hasta que el destinatario los baja.
// El servidor nunca ve contenido, contactos ni claves privadas. No se loguea nada.

const MAX_BLOB = 64 * 1024;            // 64 KB por mensaje (base64)
const MAX_PER_INBOX = 500;             // tope de mensajes pendientes por buzón
const TTL_MS = 14 * 24 * 3600 * 1000;  // se borran a los 14 días
const ID_RE = /^[A-Za-z0-9_-]{22,64}$/;
// Handle público de 8 caracteres sin I, O, 0, 1 (la app lo muestra como Trixie-XXXX-XXXX)
const HANDLE_RE = /^[A-HJ-NP-Z2-9]{8}$/;
const PUB_RE = /^[A-Za-z0-9_-]{43,128}$/;

const json = (obj, status = 200) =>
  new Response(JSON.stringify(obj), {
    status,
    headers: { "content-type": "application/json", "cache-control": "no-store" },
  });

async function sha256Hex(text) {
  const buf = await crypto.subtle.digest("SHA-256", new TextEncoder().encode(text));
  return [...new Uint8Array(buf)].map((b) => b.toString(16).padStart(2, "0")).join("");
}

function safeEqual(a, b) {
  if (a.length !== b.length) return false;
  let diff = 0;
  for (let i = 0; i < a.length; i++) diff |= a.charCodeAt(i) ^ b.charCodeAt(i);
  return diff === 0;
}

async function readBody(req, limit) {
  const text = await req.text();
  if (text.length > limit) return null;
  return text;
}

async function authInbox(req, env, inbox) {
  if (!ID_RE.test(inbox)) return false;
  const key = req.headers.get("x-read-key");
  if (!key) return false;
  const row = await env.DB.prepare("SELECT read_hash FROM inboxes WHERE id = ?").bind(inbox).first();
  if (!row) return false;
  return safeEqual(row.read_hash, await sha256Hex(key));
}

// POST /register  {id, readKey, handle, pubkey}
// El cliente genera todo al azar. Si el handle ya está tomado devuelve 409 "handle_taken":
// el cliente genera otro y reintenta.
async function register(req, env) {
  const body = await readBody(req, 2048);
  let data;
  try { data = JSON.parse(body); } catch { return json({ error: "bad_json" }, 400); }
  const { id, readKey, handle, pubkey } = data || {};
  if (
    !ID_RE.test(id || "") ||
    typeof readKey !== "string" || readKey.length < 32 || readKey.length > 128 ||
    !HANDLE_RE.test(handle || "") ||
    !PUB_RE.test(pubkey || "")
  ) {
    return json({ error: "bad_params" }, 400);
  }
  try {
    await env.DB.prepare(
      "INSERT INTO inboxes (id, read_hash, created_at, handle, pubkey) VALUES (?, ?, ?, ?, ?)"
    ).bind(id, await sha256Hex(readKey), Date.now(), handle, pubkey).run();
  } catch (e) {
    const msg = String((e && e.message) || e);
    if (msg.includes("handle")) return json({ error: "handle_taken" }, 409);
    return json({ error: "exists" }, 409);
  }
  return json({ ok: true }, 201);
}

// GET /lookup/:handle -> {pubkey, inbox}: así se agrega un contacto con solo su ID corto
async function lookup(env, handleRaw) {
  const handle = handleRaw.toUpperCase();
  if (!HANDLE_RE.test(handle)) return json({ error: "bad_handle" }, 400);
  const row = await env.DB.prepare("SELECT pubkey, id FROM inboxes WHERE handle = ?").bind(handle).first();
  if (!row) return json({ error: "not_found" }, 404);
  return json({ pubkey: row.pubkey, inbox: row.id });
}

// POST /send/:inbox  body = blob cifrado en base64 -> cualquiera con el ID puede dejar mensajes
async function send(req, env, inbox) {
  if (!ID_RE.test(inbox)) return json({ error: "bad_inbox" }, 400);
  const blob = await readBody(req, MAX_BLOB);
  if (!blob) return json({ error: "too_large_or_empty" }, 413);
  const exists = await env.DB.prepare("SELECT 1 AS x FROM inboxes WHERE id = ?").bind(inbox).first();
  if (!exists) return json({ error: "no_inbox" }, 404);
  const count = await env.DB.prepare("SELECT COUNT(*) AS n FROM messages WHERE inbox = ?").bind(inbox).first();
  if (count.n >= MAX_PER_INBOX) return json({ error: "inbox_full" }, 429);
  await env.DB.prepare("INSERT INTO messages (inbox, blob, ts) VALUES (?, ?, ?)")
    .bind(inbox, blob, Date.now())
    .run();
  return json({ ok: true }, 201);
}

// GET /fetch/:inbox?after=SEQ  (header x-read-key) -> mensajes pendientes
async function fetchMsgs(req, env, inbox, url) {
  if (!(await authInbox(req, env, inbox))) return json({ error: "unauthorized" }, 401);
  const after = Math.max(0, parseInt(url.searchParams.get("after") || "0", 10) || 0);
  const { results } = await env.DB.prepare(
    "SELECT seq, blob, ts FROM messages WHERE inbox = ? AND seq > ? ORDER BY seq LIMIT 100"
  ).bind(inbox, after).all();
  return json({ messages: results });
}

// POST /ack/:inbox  {upTo}  (header x-read-key) -> borra lo ya recibido
async function ack(req, env, inbox) {
  if (!(await authInbox(req, env, inbox))) return json({ error: "unauthorized" }, 401);
  let data;
  try { data = JSON.parse(await readBody(req, 256)); } catch { return json({ error: "bad_json" }, 400); }
  const upTo = parseInt(data && data.upTo, 10);
  if (!Number.isFinite(upTo) || upTo < 1) return json({ error: "bad_params" }, 400);
  await env.DB.prepare("DELETE FROM messages WHERE inbox = ? AND seq <= ?").bind(inbox, upTo).run();
  return json({ ok: true });
}

export default {
  async fetch(req, env) {
    const url = new URL(req.url);
    const parts = url.pathname.split("/").filter(Boolean);
    try {
      if (req.method === "POST" && parts[0] === "register") return await register(req, env);
      if (req.method === "GET" && parts[0] === "lookup" && parts[1]) return await lookup(env, parts[1]);
      if (req.method === "POST" && parts[0] === "send" && parts[1]) return await send(req, env, parts[1]);
      if (req.method === "GET" && parts[0] === "fetch" && parts[1]) return await fetchMsgs(req, env, parts[1], url);
      if (req.method === "POST" && parts[0] === "ack" && parts[1]) return await ack(req, env, parts[1]);
      return json({ error: "not_found" }, 404);
    } catch {
      return json({ error: "server" }, 500);
    }
  },

  // Cron: borra mensajes vencidos
  async scheduled(_event, env) {
    await env.DB.prepare("DELETE FROM messages WHERE ts < ?").bind(Date.now() - TTL_MS).run();
  },
};
