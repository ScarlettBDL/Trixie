package app.trixie.chat

import android.content.Context
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.asCoroutineDispatcher
import kotlinx.coroutines.launch
import org.json.JSONObject
import java.io.File
import java.util.concurrent.Executors

sealed interface LoadResult {
    data object Missing : LoadResult
    data object Corrupt : LoadResult
    class Ok(val json: JSONObject) : LoadResult
}

// Guarda el estado de la app (claves, contactos, mensajes) cifrado con el Keystore de Android
class Store(context: Context) {
    private val file = File(context.filesDir, "state.bin")
    private val tmp = File(context.filesDir, "state.tmp")

    // Un solo hilo para que las escrituras se hagan en el orden en que se pidieron
    private val writer = CoroutineScope(Executors.newSingleThreadExecutor().asCoroutineDispatcher())

    fun load(): LoadResult {
        if (!file.exists()) return LoadResult.Missing
        return try {
            val plain = Vault.open(file.readBytes())
            LoadResult.Ok(JSONObject(String(plain, Charsets.UTF_8)))
        } catch (e: Exception) {
            LoadResult.Corrupt
        }
    }

    fun save(json: String) {
        writer.launch {
            try {
                tmp.writeBytes(Vault.seal(json.toByteArray(Charsets.UTF_8)))
                tmp.renameTo(file)
            } catch (e: Exception) {
                // Si falla una escritura, la próxima la intenta de nuevo con el estado completo
            }
        }
    }
}
