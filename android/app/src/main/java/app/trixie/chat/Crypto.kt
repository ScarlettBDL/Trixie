package app.trixie.chat

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import org.json.JSONObject
import java.security.KeyFactory
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.SecureRandom
import java.security.spec.ECGenParameterSpec
import java.security.spec.PKCS8EncodedKeySpec
import java.security.spec.X509EncodedKeySpec
import javax.crypto.Cipher
import javax.crypto.KeyAgreement
import javax.crypto.KeyGenerator
import javax.crypto.Mac
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

class Identity(val privateKey: String, val publicKey: String)

class Decrypted(val from: String, val id: String, val text: String, val time: Long)

object B64 {
    private const val FLAGS = Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING
    fun enc(bytes: ByteArray): String = Base64.encodeToString(bytes, FLAGS)
    fun dec(text: String): ByteArray = Base64.decode(text, FLAGS)
}

// Cifrado de mensajes: ECDH (P-256) entre las claves de los dos + HKDF-SHA256 + AES-256-GCM.
// Cada mensaje usa una sal nueva, así que cada mensaje tiene su propia clave.
// Si el mensaje descifra bien, solo pudo escribirlo quien tiene la clave privada del remitente.
object Crypto {
    private val random = SecureRandom()

    fun randomToken(bytes: Int): String {
        val b = ByteArray(bytes)
        random.nextBytes(b)
        return B64.enc(b)
    }

    fun newIdentity(): Identity {
        val gen = KeyPairGenerator.getInstance("EC")
        gen.initialize(ECGenParameterSpec("secp256r1"), random)
        val pair = gen.generateKeyPair()
        return Identity(B64.enc(pair.private.encoded), B64.enc(pair.public.encoded))
    }

    private fun hmac(key: ByteArray, data: ByteArray): ByteArray {
        val mac = Mac.getInstance("HmacSHA256")
        mac.init(SecretKeySpec(key, "HmacSHA256"))
        return mac.doFinal(data)
    }

    // HKDF-SHA256 con una sola vuelta: da 32 bytes, justo lo que pide AES-256
    private fun hkdf(secret: ByteArray, salt: ByteArray, info: ByteArray): ByteArray {
        val prk = hmac(salt, secret)
        return hmac(prk, info + byteArrayOf(1))
    }

    private fun sharedSecret(myPrivate: String, theirPublic: String): ByteArray {
        val kf = KeyFactory.getInstance("EC")
        val priv = kf.generatePrivate(PKCS8EncodedKeySpec(B64.dec(myPrivate)))
        val pub = kf.generatePublic(X509EncodedKeySpec(B64.dec(theirPublic)))
        val agreement = KeyAgreement.getInstance("ECDH")
        agreement.init(priv)
        agreement.doPhase(pub, true)
        return agreement.generateSecret()
    }

    fun encrypt(
        myPrivate: String,
        myHandle: String,
        theirPublic: String,
        theirHandle: String,
        id: String,
        text: String,
        time: Long,
    ): String {
        val salt = ByteArray(16)
        val iv = ByteArray(12)
        random.nextBytes(salt)
        random.nextBytes(iv)
        val key = hkdf(
            sharedSecret(myPrivate, theirPublic),
            salt,
            "trixie-v1|$myHandle|$theirHandle".toByteArray(Charsets.UTF_8),
        )
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
        cipher.updateAAD("$myHandle|$theirHandle".toByteArray(Charsets.UTF_8))
        val plain = JSONObject()
            .put("id", id)
            .put("t", text)
            .put("ts", time)
            .toString()
            .toByteArray(Charsets.UTF_8)
        val ct = cipher.doFinal(plain)
        return JSONObject()
            .put("v", 1)
            .put("from", myHandle)
            .put("salt", B64.enc(salt))
            .put("iv", B64.enc(iv))
            .put("ct", B64.enc(ct))
            .toString()
    }

    // Lee quién dice haber mandado el mensaje (sin descifrar todavía)
    fun peekSender(envelope: String): String? {
        return try {
            JSONObject(envelope).getString("from")
        } catch (e: Exception) {
            null
        }
    }

    // Devuelve null si el mensaje está roto, no es para este usuario o no lo escribió ese remitente
    fun decrypt(
        myPrivate: String,
        myHandle: String,
        senderPublic: String,
        envelope: String,
    ): Decrypted? {
        return try {
            val j = JSONObject(envelope)
            val from = j.getString("from")
            val salt = B64.dec(j.getString("salt"))
            val iv = B64.dec(j.getString("iv"))
            val ct = B64.dec(j.getString("ct"))
            val key = hkdf(
                sharedSecret(myPrivate, senderPublic),
                salt,
                "trixie-v1|$from|$myHandle".toByteArray(Charsets.UTF_8),
            )
            val cipher = Cipher.getInstance("AES/GCM/NoPadding")
            cipher.init(Cipher.DECRYPT_MODE, SecretKeySpec(key, "AES"), GCMParameterSpec(128, iv))
            cipher.updateAAD("$from|$myHandle".toByteArray(Charsets.UTF_8))
            val plain = JSONObject(String(cipher.doFinal(ct), Charsets.UTF_8))
            Decrypted(from, plain.getString("id"), plain.getString("t"), plain.optLong("ts"))
        } catch (e: Exception) {
            null
        }
    }
}

// Cifra todo lo guardado en el celular con una clave que vive en el Android Keystore
object Vault {
    private const val ALIAS = "trixie_vault_v1"

    private fun key(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore")
        ks.load(null)
        val existing = ks.getKey(ALIAS, null)
        if (existing is SecretKey) return existing
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT,
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    fun seal(plain: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, key())
        val iv = cipher.iv
        val body = cipher.doFinal(plain)
        return iv + body
    }

    fun open(data: ByteArray): ByteArray {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, key(), GCMParameterSpec(128, data.copyOfRange(0, 12)))
        return cipher.doFinal(data, 12, data.size - 12)
    }
}
