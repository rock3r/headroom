package dev.sebastiano.headroom.hub.server

import java.security.GeneralSecurityException
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/** The kinds of secret. The [key] is saved, and part of the encryption, so it can never change. */
internal enum class SecretType(val key: String) {
    /** A known value that proves that the hub has the right master key. */
    KeyCheck("key-check"),
    CertificateKey("certificate-key"),
    Password("password"),
    /** The tokens or the API key of one account at its provider. */
    Credential("credential"),
    /** The accounts of one move, while it is prepared. */
    Move("move"),
    /** The public name of this hub, and the service token for it. */
    Outside("outside"),
}

/**
 * Encrypts secrets with AES-256-GCM and the hub's master key. Each value belongs to one type and
 * ID, so a value that somebody moves to another record does not open.
 */
internal class SecretBox(masterKey: ByteArray) {
    private val key = SecretKeySpec(masterKey, "AES")

    init {
        require(masterKey.size == MASTER_KEY_BYTES) { "The master key must have 256 bits" }
    }

    /** Returns a new random nonce, followed by the encrypted [plain]. */
    fun seal(type: SecretType, id: String, plain: ByteArray): ByteArray {
        val nonce = randomBytes(NONCE_BYTES)
        return nonce + cipher(Cipher.ENCRYPT_MODE, nonce, type, id).doFinal(plain)
    }

    /** Returns null when the key, the type or the ID is wrong, or when the value has changed. */
    fun open(type: SecretType, id: String, sealed: ByteArray): ByteArray? {
        if (sealed.size < NONCE_BYTES) return null
        val nonce = sealed.copyOf(NONCE_BYTES)
        return try {
            cipher(Cipher.DECRYPT_MODE, nonce, type, id)
                .doFinal(sealed, NONCE_BYTES, sealed.size - NONCE_BYTES)
        } catch (_: GeneralSecurityException) {
            null
        }
    }

    /**
     * The same text for the same [value], on this hub only. Nobody can find the value from it, or
     * test a guess, without the master key.
     */
    fun fingerprint(value: String): String {
        val own = hmac(key.encoded, "fingerprint".encodeToByteArray())
        return hmac(own, value.encodeToByteArray()).toHexString()
    }

    private fun hmac(secret: ByteArray, value: ByteArray): ByteArray =
        Mac.getInstance(HMAC).apply { init(SecretKeySpec(secret, HMAC)) }.doFinal(value)

    private fun cipher(mode: Int, nonce: ByteArray, type: SecretType, id: String): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, key, GCMParameterSpec(TAG_BITS, nonce))
            // No type has a zero byte, so no two records share this text.
            updateAAD("${type.key}\u0000$id".encodeToByteArray())
        }

    private companion object {
        const val HMAC = "HmacSHA256"
        const val NONCE_BYTES = 12
        const val TAG_BITS = 128
    }
}
