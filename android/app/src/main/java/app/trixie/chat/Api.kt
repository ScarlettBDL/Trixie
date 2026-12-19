package app.trixie.chat

import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.IOException
import java.net.HttpURLConnection
import java.net.URL

// Cliente del buzón (el Worker de Cloudflare). code = -1 significa que no hubo conexión.
object Api {
    const val BASE = "https://trixie.susurro.workers.dev"

    class Response(val code: Int, val body: String) {
        fun json(): JSONObject? = try {
            JSONObject(body)
        } catch (e: Exception) {
            null
        }

        fun error(): String = json()?.optString("error") ?: ""
    }

    private fun call(
        method: String,
        path: String,
        body: String? = null,
        headers: Map<String, String> = emptyMap(),
    ): Response {
        return try {
            val conn = URL(BASE + path).openConnection() as HttpURLConnection
            try {
                conn.requestMethod = method
                conn.connectTimeout = 10_000
                conn.readTimeout = 15_000
                for ((k, v) in headers) conn.setRequestProperty(k, v)
                if (body != null) {
                    conn.doOutput = true
                    conn.setRequestProperty("content-type", "application/json")
                    conn.outputStream.use { it.write(body.toByteArray(Charsets.UTF_8)) }
                }
                val code = conn.responseCode
                val stream = if (code in 200..299) conn.inputStream else conn.errorStream
                val text = stream?.bufferedReader(Charsets.UTF_8)?.use { it.readText() } ?: ""
                Response(code, text)
            } finally {
                conn.disconnect()
            }
        } catch (e: IOException) {
            Response(-1, "")
        }
    }

    suspend fun register(inbox: String, readKey: String, handle: String, pubKey: String): Response =
        withContext(Dispatchers.IO) {
            val body = JSONObject()
                .put("id", inbox)
                .put("readKey", readKey)
                .put("handle", handle)
                .put("pubkey", pubKey)
                .toString()
            call("POST", "/register", body)
        }

    suspend fun lookup(handle: String): Response =
        withContext(Dispatchers.IO) { call("GET", "/lookup/$handle") }

    suspend fun send(inbox: String, envelope: String): Response =
        withContext(Dispatchers.IO) { call("POST", "/send/$inbox", envelope) }

    suspend fun fetch(inbox: String, readKey: String, after: Long): Response =
        withContext(Dispatchers.IO) {
            call("GET", "/fetch/$inbox?after=$after", null, mapOf("x-read-key" to readKey))
        }

    suspend fun ack(inbox: String, readKey: String, upTo: Long): Response =
        withContext(Dispatchers.IO) {
            call(
                "POST",
                "/ack/$inbox",
                JSONObject().put("upTo", upTo).toString(),
                mapOf("x-read-key" to readKey),
            )
        }
}
