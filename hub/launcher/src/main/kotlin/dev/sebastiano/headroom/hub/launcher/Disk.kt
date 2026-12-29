package dev.sebastiano.headroom.hub.launcher

import java.nio.channels.FileChannel
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardCopyOption.ATOMIC_MOVE
import java.nio.file.StandardCopyOption.REPLACE_EXISTING
import java.nio.file.StandardOpenOption.READ
import java.nio.file.StandardOpenOption.WRITE
import java.security.MessageDigest
import java.util.HexFormat
import kotlin.io.path.deleteIfExists
import kotlin.io.path.inputStream
import kotlin.io.path.writeBytes

/**
 * Changes to files that survive a power failure. After each call the change is stored on the disk,
 * and a failure in the middle leaves the old file.
 */
internal interface Disk {
    fun write(file: Path, content: ByteArray)

    fun copy(from: Path, to: Path)

    fun delete(file: Path)
}

internal object RealDisk : Disk {
    override fun write(file: Path, content: ByteArray) = replace(file) { it.writeBytes(content) }

    override fun copy(from: Path, to: Path) = replace(to) { Files.copy(from, it, REPLACE_EXISTING) }

    override fun delete(file: Path) {
        if (file.deleteIfExists()) store(file.parent)
    }

    private fun replace(file: Path, fill: (Path) -> Unit) {
        val new = file.resolveSibling("${file.fileName}.new")
        fill(new)
        FileChannel.open(new, WRITE).use { it.force(true) }
        Files.move(new, file, ATOMIC_MOVE, REPLACE_EXISTING)
        store(file.parent)
    }

    /** A new or removed name is stored only with its folder. */
    private fun store(folder: Path) = FileChannel.open(folder, READ).use { it.force(true) }
}

internal fun Path.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    inputStream().use { input ->
        val buffer = ByteArray(BUFFER)
        while (true) {
            val count = input.read(buffer)
            if (count < 0) break
            digest.update(buffer, 0, count)
        }
    }
    return HexFormat.of().formatHex(digest.digest())
}

private const val BUFFER = 64 * 1024
