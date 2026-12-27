package dev.sebastiano.headroom.hub.server

import java.security.MessageDigest
import java.text.Normalizer
import java.util.Base64
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.PBEKeySpec

/**
 * A password as the hub saves it.
 *
 * @property encoded the method, its rounds, the salt and the result, so the rounds can grow later.
 */
internal class PasswordHash(val encoded: String) {
    fun matches(password: String): Boolean {
        val (_, rounds, salt, hash) = encoded.split(':')
        val decoder = Base64.getDecoder()
        return MessageDigest.isEqual(
            derive(password, decoder.decode(salt), rounds.toInt()),
            decoder.decode(hash),
        )
    }

    companion object {
        private const val ROUNDS = 600_000
        private const val SALT_BYTES = 16
        private const val HASH_BITS = 256

        fun of(password: String): PasswordHash {
            val salt = randomBytes(SALT_BYTES)
            val encoder = Base64.getEncoder()
            val hash = encoder.encodeToString(derive(password, salt, ROUNDS))
            return PasswordHash(
                "pbkdf2-sha256:$ROUNDS:${encoder.encodeToString(salt)}:$hash",
            )
        }

        private fun derive(password: String, salt: ByteArray, rounds: Int): ByteArray {
            // Two keyboards can write the same accented letter in two ways.
            val same = Normalizer.normalize(password, Normalizer.Form.NFKC)
            val spec = PBEKeySpec(same.toCharArray(), salt, rounds, HASH_BITS)
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        }
    }
}
