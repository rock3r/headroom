package dev.sebastiano.headroom.hub.server

import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64

internal const val MASTER_KEY_BYTES = 32

/** Reads the 256-bit master key: one line of Base64, as `openssl rand -base64 32` writes it. */
internal fun readMasterKey(file: Path): ByteArray {
    val text =
        try {
            Files.readString(file).trim()
        } catch (error: IOException) {
            throw HubStartException("The hub cannot read the master key's file, $file.", error)
        }
    // The cause could contain a part of the key, so it stays out of the log.
    val key = runCatching { Base64.getDecoder().decode(text) }.getOrNull()
    if (key?.size != MASTER_KEY_BYTES) {
        throw HubStartException(
            "The master key in $file must be 32 random bytes in Base64. " +
                "Make one with: openssl rand -base64 32",
        )
    }
    return key
}
