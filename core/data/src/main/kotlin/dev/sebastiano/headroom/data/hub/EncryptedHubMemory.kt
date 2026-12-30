package dev.sebastiano.headroom.data.hub

import dev.sebastiano.headroom.data.account.CredentialCipher
import dev.sebastiano.headroom.hub.client.HubMemory
import java.io.File
import java.io.IOException
import java.security.GeneralSecurityException

/**
 * Keeps the connection to the hub, which has a token, encrypted in [file]. The file must be one
 * that Android does not back up: a new phone is another device for the hub, and pairs by itself.
 */
internal class EncryptedHubMemory(private val file: File, private val cipher: CredentialCipher) :
    HubMemory {
    override fun load(): String? =
        try {
            if (file.exists()) cipher.decrypt(file.readBytes(), NAME).decodeToString() else null
        } catch (_: IOException) {
            null
        } catch (_: GeneralSecurityException) {
            null
        }

    override fun save(text: String): Boolean {
        val new = File(file.path + ".new")
        return try {
            new.writeBytes(cipher.encrypt(text.encodeToByteArray(), NAME))
            new.renameTo(file)
        } catch (_: IOException) {
            false
        } catch (_: GeneralSecurityException) {
            false
        }
    }

    override fun clear(): Boolean = !file.exists() || file.delete()

    private companion object {
        /** Binds the text to its place, so that no other secret can stand in for it. */
        val NAME = "headroom-hub".encodeToByteArray()
    }
}
