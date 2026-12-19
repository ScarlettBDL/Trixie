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
import java.io.File
import java.security.SecureRandom

sealed interface Route {
    data object Permissions : Route
    data object Profile : Route
    data object Home : Route
    data object AddContact : Route
    data class Chat(val handle: String) : Route
}

class Contact(val handle: String, name: String, blocked: Boolean = false) {
    var name by mutableStateOf(name)
    var blocked by mutableStateOf(blocked)
}

class ChatMessage(
    val handle: String,
    val text: String,
    val mine: Boolean,
    val time: Long = System.currentTimeMillis(),
)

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

    // Acepta "Trixie-ABCD-EFGH", "abcd efgh" o "ABCDEFGH". Devuelve el handle o null si no es válido.
    fun parse(input: String): String? {
        val cleaned = input.uppercase().filter { it.isLetterOrDigit() }.removePrefix("TRIXIE")
        return if (cleaned.length == 8 && cleaned.all { it in ALPHABET }) cleaned else null
    }
}

class AppViewModel(app: Application) : AndroidViewModel(app) {
    private val prefs = app.getSharedPreferences("trixie", Context.MODE_PRIVATE)
    private val avatarFile = File(app.filesDir, "avatar.img")

    var nickname by mutableStateOf(prefs.getString("nickname", "") ?: "")
        private set

    var handle by mutableStateOf(prefs.getString("handle", "") ?: "")
        private set

    var avatar by mutableStateOf<ImageBitmap?>(null)
        private set

    var route by mutableStateOf<Route>(
        if (prefs.getBoolean("onboarded", false)) Route.Home else Route.Permissions
    )
        private set

    var homeTab by mutableIntStateOf(0)

    val contacts = mutableStateListOf<Contact>()
    val messages = mutableStateListOf<ChatMessage>()

    val hasProfile: Boolean get() = handle.length == 8
    val displayId: String get() = if (hasProfile) TrixieId.format(handle) else ""

    init {
        if (avatarFile.exists()) avatar = decodeAvatar(avatarFile)
    }

    fun go(target: Route) {
        route = target
    }

    fun createProfile(nick: String) {
        val clean = nick.trim().take(24)
        if (clean.isEmpty()) return
        val h = if (hasProfile) handle else TrixieId.generate()
        nickname = clean
        handle = h
        prefs.edit()
            .putString("nickname", clean)
            .putString("handle", h)
            .putBoolean("onboarded", true)
            .apply()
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

    // Devuelve un mensaje de error, o null si el contacto se agregó bien
    fun addContact(input: String, alias: String): String? {
        val h = TrixieId.parse(input)
            ?: return "Ese ID no es válido. Tiene que ser como Trixie-XXXX-XXXX."
        if (h == handle) return "Ese es tu propio ID."
        if (contacts.any { it.handle == h }) return "Ya tenés a esa persona en tus contactos."
        val name = alias.trim().ifEmpty { TrixieId.format(h) }
        contacts.add(Contact(h, name))
        route = Route.Chat(h)
        return null
    }

    fun send(to: String, text: String) {
        val t = text.trim()
        if (t.isEmpty()) return
        val contact = contacts.firstOrNull { it.handle == to } ?: return
        if (contact.blocked) return
        messages.add(ChatMessage(to, t, mine = true))
    }

    fun removeContact(target: String) {
        contacts.removeAll { it.handle == target }
        messages.removeAll { it.handle == target }
        route = Route.Home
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
