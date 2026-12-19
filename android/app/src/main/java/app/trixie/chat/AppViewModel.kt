package app.trixie.chat

import android.app.Application
import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Matrix
import android.media.ExifInterface
import android.net.Uri
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.SecureRandom
import java.util.UUID

sealed interface Route {
    data object Permissions : Route
    data object Profile : Route
    data object Home : Route
    data object AddContact : Route
    data class Chat(val handle: String) : Route
}

class Contact(
    val handle: String,
    name: String,
    val pubKey: String,
    val inbox: String,
    blocked: Boolean = false,
) {
    var name by mutableStateOf(name)
    var blocked by mutableStateOf(blocked)
}

object MsgStatus {
    const val PENDING = 0
    const val SENT = 1
    const val FAILED = 2
}

class ChatMessage(
    val id: String,
    val handle: String,
    val text: String,
    val mine: Boolean,
    val time: Long = System.currentTimeMillis(),
    status: Int = MsgStatus.SENT,
) {
    var status by mutableIntStateOf(status)
}

object TrixieId {
    // Sin I, O, 0, 1 para que no se confundan al dictarlo o copiarlo
    private const val ALPHABET = "ABCDEFGHJKLMNPQRSTUVWXYZ23456789"
    private val random = SecureRandom()

    fun generate(): String {
        val sb = StringBuilder(8)
        repeat(8) { sb.append(ALPHABET[random.nextInt(ALPHABET.length)]) }
        return sb.toString()
    }

    fun format(handle: String): String =
        "Trixie-${handle.substring(0, 4)}-${handle.substring(4, 8)}"

    fun isValid(handle: String): Boolean =
        handle.length == 8 && handle.all { it in ALPHABET }

    // Acepta "Trixie-ABCD-EFGH", "abcd efgh" o "ABCDEFGH". Devuelve el handle o null si no es válido.
    fun parse(input: String): String? {
        val cleaned = input.uppercase().filter { it.isLetterOrDigit() }.removePrefix("TRIXIE")
        return if (isValid(cleaned)) cleaned else null
    }
}

private enum class RegResult { OK, OFFLINE, ERROR }

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("trixie", Context.MODE_PRIVATE)
    private val avatarFile = File(app.filesDir, "avatar.img")
    private val store = Store(app)

    var nickname by mutableStateOf("")
        private set

    var handle by mutableStateOf("")
        private set

    var registered by mutableStateOf(false)
        private set

    // false cuando el último intento de hablar con el servidor falló por falta de conexión
    var online by mutableStateOf(true)
        private set

    var fatalError by mutableStateOf<String?>(null)
        private set

    var avatar by mutableStateOf<ImageBitmap?>(null)
        private set

    var route by mutableStateOf<Route>(Route.Permissions)
        private set

    var homeTab by mutableIntStateOf(0)

    var profileBusy by mutableStateOf(false)
        private set

    var profileError by mutableStateOf<String?>(null)
        private set

    var addBusy by mutableStateOf(false)
        private set

    var addError by mutableStateOf<String?>(null)
        private set

    val contacts = mutableStateListOf<Contact>()
    val messages = mutableStateListOf<ChatMessage>()

    // Datos que no se muestran en pantalla
    private var privKey = ""
    private var pubKey = ""
    private var inbox = ""
    private var readKey = ""
    private var lastSeq = 0L
    private var onboarded = false

    private val regMutex = Mutex()
    private val sendMutex = Mutex()
    private var syncJob: Job? = null

    // El perfil está completo cuando ya tiene ID y el servidor lo registró
    val hasProfile: Boolean get() = TrixieId.isValid(handle) && registered
    val displayId: String get() = if (TrixieId.isValid(handle)) TrixieId.format(handle) else ""

    init {
        when (val loaded = store.load()) {
            is LoadResult.Ok -> restore(loaded.json)
            LoadResult.Missing -> migrateLegacy()
            LoadResult.Corrupt -> fatalError =
                "No se pudieron abrir los datos guardados de la app. " +
                    "Si reinstalaste Trixie o restauraste el celular, esos datos no se pueden recuperar."
        }
        route = if (onboarded) Route.Home else Route.Permissions
        if (avatarFile.exists()) avatar = decodeAvatar(avatarFile)
    }

    // ---------- Guardado local ----------

    private fun restore(j: JSONObject) {
        nickname = j.optString("nickname")
        handle = j.optString("handle")
        privKey = j.optString("priv")
        pubKey = j.optString("pub")
        inbox = j.optString("inbox")
        readKey = j.optString("readKey")
        registered = j.optBoolean("registered")
        lastSeq = j.optLong("lastSeq")
        onboarded = j.optBoolean("onboarded")

        val cs = j.optJSONArray("contacts") ?: JSONArray()
        for (i in 0 until cs.length()) {
            val c = cs.getJSONObject(i)
            contacts.add(
                Contact(
                    handle = c.getString("handle"),
                    name = c.getString("name"),
                    pubKey = c.getString("pub"),
                    inbox = c.getString("inbox"),
                    blocked = c.optBoolean("blocked"),
                )
            )
        }
        val ms = j.optJSONArray("messages") ?: JSONArray()
        for (i in 0 until ms.length()) {
            val m = ms.getJSONObject(i)
            messages.add(
                ChatMessage(
                    id = m.getString("id"),
                    handle = m.getString("handle"),
                    text = m.getString("text"),
                    mine = m.getBoolean("mine"),
                    time = m.optLong("time"),
                    status = m.optInt("status", MsgStatus.SENT),
                )
            )
        }
    }

    // La primera versión de la app solo guardaba apodo e ID en preferencias; se conservan
    private fun migrateLegacy() {
        val h = prefs.getString("handle", "") ?: ""
        if (TrixieId.isValid(h)) {
            nickname = prefs.getString("nickname", "") ?: ""
            handle = h
            onboarded = prefs.getBoolean("onboarded", false)
            persist()
        }
    }

    private fun persist() {
        val cs = JSONArray()
        for (c in contacts) {
            cs.put(
                JSONObject()
                    .put("handle", c.handle)
                    .put("name", c.name)
                    .put("pub", c.pubKey)
                    .put("inbox", c.inbox)
                    .put("blocked", c.blocked)
            )
        }
        val ms = JSONArray()
        for (m in messages) {
            ms.put(
                JSONObject()
                    .put("id", m.id)
                    .put("handle", m.handle)
                    .put("text", m.text)
                    .put("mine", m.mine)
                    .put("time", m.time)
                    .put("status", m.status)
            )
        }
        val j = JSONObject()
            .put("nickname", nickname)
            .put("handle", handle)
            .put("priv", privKey)
            .put("pub", pubKey)
            .put("inbox", inbox)
            .put("readKey", readKey)
            .put("registered", registered)
            .put("lastSeq", lastSeq)
            .put("onboarded", onboarded)
            .put("contacts", cs)
            .put("messages", ms)
        store.save(j.toString())
    }

    // ---------- Navegación ----------

    fun go(target: Route) {
        addError = null
        route = target
    }

    fun clearAddError() {
        addError = null
    }

    // ---------- Perfil y registro en el servidor ----------

    fun createProfile(nick: String) {
        val clean = nick.trim().take(24)
        if (clean.isEmpty() || profileBusy) return
        profileBusy = true
        profileError = null
        viewModelScope.launch {
            nickname = clean
            val result = registerIdentity()
            profileBusy = false
            when (result) {
                RegResult.OK -> {
                    onboarded = true
                    persist()
                }
                RegResult.OFFLINE ->
                    profileError = "No hay conexión con el servidor. Revisá tu internet y volvé a intentar."
                RegResult.ERROR ->
                    profileError = "El servidor no pudo crear tu ID. Probá de nuevo en un rato."
            }
        }
    }

    // Genera las claves la primera vez y registra el buzón. Si el ID ya está tomado, prueba con otro.
    private suspend fun registerIdentity(): RegResult = regMutex.withLock {
        if (registered) return@withLock RegResult.OK
        if (privKey.isEmpty() || pubKey.isEmpty()) {
            val id = Crypto.newIdentity()
            privKey = id.privateKey
            pubKey = id.publicKey
        }
        if (inbox.isEmpty()) inbox = Crypto.randomToken(24)
        if (readKey.isEmpty()) readKey = Crypto.randomToken(32)

        repeat(6) {
            if (!TrixieId.isValid(handle)) handle = TrixieId.generate()
            val r = Api.register(inbox, readKey, handle, pubKey)
            when {
                r.code == 201 -> {
                    registered = true
                    online = true
                    persist()
                    return@withLock RegResult.OK
                }
                r.code == -1 -> {
                    online = false
                    return@withLock RegResult.OFFLINE
                }
                r.code == 409 && r.error() == "handle_taken" -> handle = TrixieId.generate()
                r.code == 409 -> inbox = Crypto.randomToken(24)
                else -> return@withLock RegResult.ERROR
            }
        }
        RegResult.ERROR
    }

    fun setAvatar(uri: Uri) {
        try {
            getApplication<Application>().contentResolver.openInputStream(uri)?.use { input ->
                avatarFile.outputStream().use { out -> input.copyTo(out) }
            }
            avatar = decodeAvatar(avatarFile)
        } catch (e: Exception) {
            // Si falla, se queda con la foto anterior
        }
    }

    // ---------- Contactos ----------

    // Busca el ID en el servidor para traer la clave pública de esa persona
    fun addContact(input: String, alias: String) {
        if (addBusy) return
        val h = TrixieId.parse(input)
        if (h == null) {
            addError = "Ese ID no es válido. Tiene que ser como Trixie-XXXX-XXXX."
            return
        }
        if (h == handle) {
            addError = "Ese es tu propio ID."
            return
        }
        if (contacts.any { it.handle == h }) {
            addError = "Ya tenés a esa persona en tus contactos."
            return
        }
        addBusy = true
        addError = null
        viewModelScope.launch {
            val r = Api.lookup(h)
            addBusy = false
            val body = r.json()
            when {
                r.code == 200 && body != null -> {
                    online = true
                    val name = alias.trim().ifEmpty { TrixieId.format(h) }
                    contacts.add(Contact(h, name, body.getString("pubkey"), body.getString("inbox")))
                    persist()
                    route = Route.Chat(h)
                }
                r.code == 404 -> addError = "No existe nadie con ese ID. Revisá que esté bien escrito."
                r.code == -1 -> {
                    online = false
                    addError = "No hay conexión con el servidor. Probá de nuevo."
                }
                else -> addError = "El servidor no respondió bien (código ${r.code})."
            }
        }
    }

    fun toggleBlock(contact: Contact) {
        contact.blocked = !contact.blocked
        persist()
    }

    fun removeContact(target: String) {
        contacts.removeAll { it.handle == target }
        messages.removeAll { it.handle == target }
        persist()
        route = Route.Home
    }

    // ---------- Mensajes ----------

    fun send(to: String, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val contact = contacts.firstOrNull { it.handle == to } ?: return
        if (contact.blocked) return
        messages.add(
            ChatMessage(
                id = UUID.randomUUID().toString(),
                handle = to,
                text = t,
                mine = true,
                status = MsgStatus.PENDING,
            )
        )
        persist()
        viewModelScope.launch { flushPending() }
    }

    // Reintenta lo que está pendiente. Si no hay red, queda en cola hasta el próximo intento.
    private suspend fun flushPending() = sendMutex.withLock {
        if (!registered) return@withLock
        val pending = messages.filter { it.mine && it.status == MsgStatus.PENDING }
        if (pending.isEmpty()) return@withLock
        for (m in pending) {
            val contact = contacts.firstOrNull { it.handle == m.handle }
            if (contact == null) {
                m.status = MsgStatus.FAILED
                continue
            }
            val envelope = try {
                Crypto.encrypt(privKey, handle, contact.pubKey, contact.handle, m.id, m.text, m.time)
            } catch (e: Exception) {
                null
            }
            if (envelope == null) {
                m.status = MsgStatus.FAILED
                continue
            }
            val r = Api.send(contact.inbox, envelope)
            if (r.code == -1) {
                online = false
                break
            }
            online = true
            m.status = if (r.code == 201) MsgStatus.SENT else MsgStatus.FAILED
        }
        persist()
    }

    private suspend fun fetchIncoming() {
        val r = Api.fetch(inbox, readKey, lastSeq)
        if (r.code == -1) {
            online = false
            return
        }
        online = true
        if (r.code == 401) {
            // El servidor no reconoce el buzón: se vuelve a registrar en la próxima vuelta
            registered = false
            persist()
            return
        }
        if (r.code != 200) return
        val list = r.json()?.optJSONArray("messages") ?: return
        if (list.length() == 0) return

        var doneSeq = lastSeq
        var changed = false
        for (i in 0 until list.length()) {
            val item = list.getJSONObject(i)
            val seq = item.getLong("seq")
            val outcome = processIncoming(item.getString("blob"))
            if (outcome == Incoming.RETRY) break
            if (outcome == Incoming.ADDED) changed = true
            doneSeq = seq
        }
        if (doneSeq > lastSeq) {
            val ack = Api.ack(inbox, readKey, doneSeq)
            if (ack.code == 200) lastSeq = doneSeq
            changed = true
        }
        if (changed) persist()
    }

    private enum class Incoming { ADDED, DROPPED, RETRY }

    private suspend fun processIncoming(envelope: String): Incoming {
        val from = Crypto.peekSender(envelope) ?: return Incoming.DROPPED
        if (!TrixieId.isValid(from) || from == handle) return Incoming.DROPPED

        val known = contacts.firstOrNull { it.handle == from }
        var newContact: Contact? = null
        val senderKey: String
        if (known != null) {
            if (known.blocked) return Incoming.DROPPED
            senderKey = known.pubKey
        } else {
            // Alguien nuevo te escribió: se trae su clave del servidor
            val r = Api.lookup(from)
            if (r.code == -1) return Incoming.RETRY
            val body = r.json()
            if (r.code != 200 || body == null) return Incoming.DROPPED
            senderKey = body.getString("pubkey")
            newContact = Contact(from, TrixieId.format(from), senderKey, body.getString("inbox"))
        }

        val plain = Crypto.decrypt(privKey, handle, senderKey, envelope) ?: return Incoming.DROPPED
        if (plain.from != from) return Incoming.DROPPED
        if (messages.any { it.id == plain.id }) return Incoming.DROPPED

        // Solo se agrega a la persona nueva si el mensaje descifró bien
        if (newContact != null) contacts.add(newContact)
        val now = System.currentTimeMillis()
        val time = if (plain.time in 1L..(now + 5 * 60_000L)) plain.time else now
        messages.add(ChatMessage(plain.id, from, plain.text, mine = false, time = time))
        return Incoming.ADDED
    }

    // ---------- Sincronización con el buzón ----------

    // Mientras la app está abierta, cada pocos segundos manda lo pendiente y busca mensajes nuevos
    fun startSync() {
        if (fatalError != null || syncJob?.isActive == true) return
        syncJob = viewModelScope.launch {
            while (isActive) {
                syncOnce()
                delay(if (online) 3_000L else 8_000L)
            }
        }
    }

    fun stopSync() {
        syncJob?.cancel()
        syncJob = null
    }

    private suspend fun syncOnce() {
        if (!onboarded) return
        if (!registered && registerIdentity() != RegResult.OK) return
        flushPending()
        fetchIncoming()
    }
}

private fun decodeAvatar(file: File, maxSide: Int = 640): ImageBitmap? {
    return try {
        val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
        BitmapFactory.decodeFile(file.path, bounds)
        var sample = 1
        while (bounds.outWidth / (sample * 2) >= maxSide || bounds.outHeight / (sample * 2) >= maxSide) {
            sample *= 2
        }
        val options = BitmapFactory.Options().apply { inSampleSize = sample }
        val raw = BitmapFactory.decodeFile(file.path, options) ?: return null
        val degrees = when (
            ExifInterface(file.path).getAttributeInt(
                ExifInterface.TAG_ORIENTATION,
                ExifInterface.ORIENTATION_NORMAL,
            )
        ) {
            ExifInterface.ORIENTATION_ROTATE_90 -> 90f
            ExifInterface.ORIENTATION_ROTATE_180 -> 180f
            ExifInterface.ORIENTATION_ROTATE_270 -> 270f
            else -> 0f
        }
        val bitmap = if (degrees == 0f) {
            raw
        } else {
            val matrix = Matrix().apply { postRotate(degrees) }
            Bitmap.createBitmap(raw, 0, 0, raw.width, raw.height, matrix, true)
        }
        bitmap.asImageBitmap()
    } catch (e: Exception) {
        null
    }
}
