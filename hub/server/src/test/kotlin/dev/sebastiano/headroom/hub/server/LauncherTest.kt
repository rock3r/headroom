package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.launcher.runHub
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.outputStream
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
import kotlin.system.exitProcess
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir

/** Runs the released archive of the real server with the real launcher, as a host does. */
@Timeout(value = 180, unit = TimeUnit.SECONDS)
class LauncherTest {
    @TempDir lateinit var temp: Path

    private val root = newKeys()
    private val releaseKey = newKeys()
    private val port = freePort()

    private val journal
        get() = temp.resolve("data/launcher/journal").readText()

    @Test
    fun `starts the server, and stops it with the launcher`() {
        release(build = 1)
        val log = run {
            assertEquals(200, HubClient(port).get(HubProtocol.HELLO_PATH).statusCode())
        }
        assertContains(log, "ready on port $port")
        // The server has closed its database.
        val leftover = temp.resolve("data/hub.db-journal")
        assertTrue(!leftover.exists() || leftover.fileSize() == 0L)
    }

    @Test
    fun `tries a new version, and keeps its data and identity`() {
        release(build = 1)
        lateinit var before: String
        run { before = HubClient(port).get(HubProtocol.HELLO_PATH).body() }
        release(build = 2)
        val log = run { assertEquals(before, HubClient(port).get(HubProtocol.HELLO_PATH).body()) }
        assertContains(log, "Version 1.2.0 is installed.")
        assertContains(journal, "Accepted")
    }

    @Test
    fun `goes back to the old version when the new one does not start`() {
        release(build = 1)
        lateinit var before: String
        run { before = HubClient(port).get(HubProtocol.HELLO_PATH).body() }
        release(build = 2, archive = brokenArchive())
        val log = run { assertEquals(before, HubClient(port).get(HubProtocol.HELLO_PATH).body()) }
        assertContains(log, "Version 1.2.0 did not work. Version 1.1.0 starts again.")
        assertContains(journal, "RolledBack")
    }

    @Test
    fun `waits for the old server when the launcher was killed`() {
        release(build = 1)
        lateinit var before: String
        run { before = HubClient(port).get(HubProtocol.HELLO_PATH).body() }
        val killed = start()
        val reader = killed.errorReader()
        while ("ready on port" !in (reader.readLine() ?: error("The hub ended"))) continue
        killed.destroyForcibly().waitFor()
        val log = run { assertEquals(before, HubClient(port).get(HubProtocol.HELLO_PATH).body()) }
        assertContains(log, "Waiting for the last server to end.")
    }

    @Test
    fun `says why it cannot start`() {
        // There is no master key.
        release(build = 1)
        val process = start()
        val log = process.errorReader().readText()
        assertEquals(1, process.waitFor())
        assertContains(log, "key")
        assertFalse("\tat " in log, log)
    }

    /** Runs the hub until [whileReady] is done. Returns the log. */
    private fun run(whileReady: () -> Unit): String {
        temp.resolve("key").writeText(Base64.getEncoder().encodeToString(ByteArray(32) { 1 }))
        val process = start()
        val log = StringBuilder()
        try {
            val reader = process.errorReader()
            while ("ready on port" !in log) {
                log.appendLine(reader.readLine() ?: error("The hub ended:\n$log"))
            }
            whileReady()
        } finally {
            process.destroy()
        }
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "The hub did not stop")
        assertTrue(process.toHandle().descendants().toList().isEmpty())
        return log.toString()
    }

    private fun start(): Process =
        ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                "dev.sebastiano.headroom.hub.server.LauncherTestKt",
                Base64.getEncoder().encodeToString(root.public.encoded),
                "bundled",
            )
            // The folders below are relative on purpose.
            .directory(temp.toFile())
            .apply {
                environment().keys.removeIf { it.startsWith("HEADROOM_HUB") }
                environment() +=
                    mapOf(
                        HubConfig.DATA to "data",
                        HubConfig.KEY_FILE to "key",
                        HubConfig.HOST to "127.0.0.1",
                        HubConfig.PORT to "$port",
                    )
            }
            .start()

    private fun release(
        build: Int,
        archive: Path = Path.of(System.getProperty("headroom.hub.archive")),
    ) {
        val folder = temp.resolve("bundled").createDirectories()
        val bytes = archive.readBytes()
        folder.resolve("server.zip").writeBytes(bytes)
        val key = Base64.getEncoder().encodeToString(releaseKey.public.encoded)
        val files =
            mapOf(
                "release.txt" to
                    releaseKey to
                    listOf(
                        "headroom-hub-release 1",
                        "version=1.$build.0",
                        "build=$build",
                        "launcher=1",
                        "size=${bytes.size}",
                        "sha256=" +
                            MessageDigest.getInstance("SHA-256").digest(bytes).toHexString(),
                    ),
                "keys.txt" to root to listOf("headroom-hub-keys 1", "number=1", "key=$key"),
            )
        for ((file, lines) in files) {
            val (name, signer) = file
            val text = lines.joinToString("\n", postfix = "\n").encodeToByteArray()
            folder.resolve(name).writeBytes(text)
            folder.resolve("$name.sig").writeBytes(signer.sign(text))
        }
    }

    /** Java starts, and then does not find the server. */
    private fun brokenArchive(): Path {
        val file = temp.resolve("broken.zip")
        ZipOutputStream(file.outputStream()).use {
            it.putNextEntry(ZipEntry("arguments"))
            it.write("-cp lib/* nothing.Here".encodeToByteArray())
        }
        return file
    }

    private fun newKeys(): KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

    private fun KeyPair.sign(content: ByteArray): ByteArray =
        Signature.getInstance("Ed25519").run {
            initSign(private)
            update(content)
            sign()
        }
}

/** The launcher as a program of its own, with a key that exists only during the test. */
fun main(args: Array<String>) {
    exitProcess(runHub(args[0], Path.of(args[1]), System.getenv()))
}
