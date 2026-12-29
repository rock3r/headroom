package dev.sebastiano.headroom.hub.launcher

import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.security.MessageDigest
import java.util.HexFormat
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir

class ServerArchiveTest {
    @TempDir lateinit var folder: Path

    private val archive
        get() = folder.resolve("server.zip")

    private val target
        get() = folder.resolve("server")

    @Test
    fun `the files of the server are unpacked`() {
        zip("lib/" to "", "lib/server.jar" to "server", "lib/more/other.jar" to "other")
        unpack()
        assertEquals("server", target.resolve("lib/server.jar").readText())
        assertEquals("other", target.resolve("lib/more/other.jar").readText())
    }

    @Test
    fun `a changed archive is never unpacked`() {
        zip("lib/server.jar" to "server")
        val (size, sha256) = archive.fileSize() to sha256()
        archive.writeBytes(archive.readBytes().also { it[40] = (it[40] + 1).toByte() })
        refused("not the one that was released") { unpackServer(archive, size, sha256, target) }
        archive.writeBytes(archive.readBytes() + 0)
        refused("size") { unpackServer(archive, size, sha256(), target) }
    }

    @Test
    fun `a path that leads out of the folder is refused`() {
        val paths =
            listOf(
                "../evil",
                "lib/../../evil",
                "/evil",
                "lib//evil",
                "./evil",
                """lib\..\..\evil""",
                "C:evil",
                "evil\u0000.jar",
            )
        for (path in paths) {
            zip("lib/server.jar" to "server", path to "evil")
            refused("path") { unpack() }
            assertEquals(listOf("server.zip"), folder.listDirectoryEntries().map { it.name }, path)
        }
    }

    @Test
    fun `a file inside another file is refused`() {
        zip("lib" to "file", "lib/server.jar" to "server")
        refused("cannot be unpacked") { unpack() }
        assertFalse(target.exists())
    }

    @Test
    fun `an archive that is no archive is refused`() {
        archive.writeText("This is no archive")
        refused("no files") { unpack() }
        assertFalse(target.exists())
    }

    @Test
    fun `a folder that is already there is not touched`() {
        zip("lib/server.jar" to "server")
        target.createDirectory().resolve("mine").writeText("mine")
        refused("already there") { unpack() }
        assertEquals("mine", target.resolve("mine").readText())
    }

    private fun unpack() = unpackServer(archive, archive.fileSize(), sha256(), target)

    private fun sha256() =
        HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(archive.readBytes()))

    private fun zip(vararg files: Pair<String, String>) {
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use { zip ->
            for ((name, content) in files) {
                zip.putNextEntry(ZipEntry(name))
                zip.write(content.encodeToByteArray())
                zip.closeEntry()
            }
        }
        archive.writeBytes(bytes.toByteArray())
    }

    private fun refused(why: String, block: () -> Unit) {
        assertContains(assertFailsWith<ReleaseRefusedException> { block() }.message!!, why)
    }
}
