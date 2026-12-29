package dev.sebastiano.headroom.hub.launcher

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.io.RandomAccessFile
import java.nio.channels.Channels
import java.nio.file.Files
import java.nio.file.Path
import java.security.DigestOutputStream
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipInputStream
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists

/**
 * Unpacks the ZIP [archive] of a server into the new folder [target], after a check that it is the
 * one with this [size] and [sha256].
 *
 * It creates only ordinary files and folders. A link in the archive becomes a file with the link's
 * target as text, so nothing can be written or read through it.
 *
 * @throws ReleaseRefusedException if the archive must not be used. [target] is then not there.
 */
@OptIn(ExperimentalPathApi::class)
internal fun unpackServer(archive: Path, size: Long, sha256: String, target: Path) {
    if (target.exists()) refuse("The folder for the server is already there.")
    try {
        // Read twice through one open file. Another file put in its place in between changes
        // nothing.
        RandomAccessFile(archive.toFile(), "r").use { file ->
            if (file.length() != size) refuse("The server's archive does not have the right size.")
            val content = Channels.newInputStream(file.channel)
            if (content.sha256() != sha256) {
                refuse("The server's archive is not the one that was released.")
            }
            file.seek(0)
            target.createDirectory()
            unpack(ZipInputStream(content.buffered()), target)
        }
    } catch (error: IOException) {
        target.deleteRecursively()
        refuse("The server's archive cannot be unpacked.", error)
    } catch (error: ReleaseRefusedException) {
        target.deleteRecursively()
        throw error
    }
}

private fun unpack(zip: ZipInputStream, target: Path) {
    var files = 0
    while (true) {
        val entry = zip.nextEntry ?: break
        val path = target.resolve(entry.name.asSafePath())
        if (entry.isDirectory) {
            path.createDirectories()
        } else {
            path.parent.createDirectories()
            // Fails when the file is already there.
            Files.copy(zip, path)
            files++
        }
    }
    if (files == 0) refuse("The server's archive has no files.")
}

private fun String.asSafePath(): String {
    val parts = removeSuffix("/").split('/')
    if (parts.any { it == "." || it == ".." || !SAFE_NAME.matches(it) }) {
        refuse("The server's archive has a path that is not allowed.")
    }
    return parts.joinToString("/")
}

private fun InputStream.sha256(): String {
    val digest = MessageDigest.getInstance("SHA-256")
    transferTo(DigestOutputStream(OutputStream.nullOutputStream(), digest))
    return HexFormat.of().formatHex(digest.digest())
}

/** What the names of Java libraries need, and nothing with a meaning for a file system. */
private val SAFE_NAME = Regex("[0-9A-Za-z._+@-]+")
