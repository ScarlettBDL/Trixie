// Buzón privado: guarda mensajes YA CIFRADOS hasta que el destinatario los baja.
// El servidor nunca ve contenido, contactos ni claves privadas. No se loguea nada.

const MAX_BLOB = 64 * 1024;            // 64 KB por mensaje (base64)
const MAX_PER_INBOX = 500;             // tope de mensajes pendientes por buzón
const TTL_MS = 14 * 24 * 3600 * 1000;  // se borran a los 14 días
const ID_RE = /^[A-Za-z0-9_-]{22,64}$/;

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

// POST /register  {id, readKey}  -> crea un buzón (el cliente genera ambos al azar)
async function register(req, env) {
  const body = await readBody(req, 1024);
  let data;
  try { data = JSON.parse(body); } catch { return json({ error: "bad_json" }, 400); }
  const { id, readKey } = data || {};
  if (!ID_RE.test(id || "") || typeof readKey !== "string" || readKey.length < 32 || readKey.length > 128) {
    return json({ error: "bad_params" }, 400);
  }
  const res = await env.DB.prepare("INSERT OR IGNORE INTO inboxes (id, read_hash, created_at) VALUES (?, ?, ?)")
    .bind(id, await sha256Hex(readKey), Date.now())
    .run();
  if (!res.meta.changes) return json({ error: "exists" }, 409);
  return json({ ok: true }, 201);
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
