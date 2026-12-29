package dev.sebastiano.headroom.hub.launcher

import java.io.ByteArrayOutputStream
import java.nio.file.Path
import java.security.KeyPair
import java.security.MessageDigest
import java.util.HexFormat
import java.util.concurrent.TimeUnit
import java.util.zip.ZipEntry
import java.util.zip.ZipOutputStream
import kotlin.io.path.appendText
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteExisting
import kotlin.io.path.div
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.name
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir

/** The whole launcher, with real processes. [main] in `FakeServer.kt` is the server. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class LauncherTest {
    @TempDir lateinit var folder: Path

    private val root = newKeys()
    private val releaseKey = newKeys()
    private val log = mutableListOf<String>()

    private val data
        get() = (folder / "data").createDirectories()

    private val history
        get() = (data / "hub.db").readText().trim().lines()

    @Test
    fun `the first start uses the server of the package`() {
        release("bundled", 10)
        assertEquals(7, launcher().run())
        assertEquals(listOf("10 used"), history)
    }

    @Test
    fun `a downloaded release replaces the running server`() {
        release("bundled", 10, "update")
        release("offered", 11)
        assertEquals(7, launcher().run())
        assertEquals(listOf("10 used", "11 tried", "11 used"), history)
        // The package still has the old server, and the hub never goes back to it.
        launcher().run()
        assertEquals("11 used", history.last())
        assertEquals(listOf("11.zip"), archives())
    }

    @Test
    fun `a release that fails its trial is taken back`() {
        for (failure in listOf("crash", "lie")) {
            (folder / "data" / "hub.db").toFile().delete()
            (folder / "launcher").toFile().deleteRecursively()
            release("bundled", 10, "update")
            release("offered", 11, failure)
            launcher().run()
            assertEquals(listOf("10 used", "10 used"), history, failure)
            assertContains(log.last(), "did not work")
        }
    }

    @Test
    fun `a release that never answers is taken back`() {
        release("bundled", 10, "update")
        release("offered", 11, "silent")
        val launcher = launcher { server ->
            object : RunningServer by server {
                override fun passesTrial(limit: Duration) = server.passesTrial(1.seconds)
            }
        }
        launcher.run()
        assertEquals(listOf("10 used", "10 used"), history)
    }

    @Test
    fun `a refused release does not stop the running server`() {
        release("bundled", 10, "update")
        release("offered", 11, key = newKeys())
        launcher().run()
        assertEquals(1, history.count { it == "10 used" })
        assertContains(history.last(), "refused No trusted key")
    }

    @Test
    fun `a newer package brings a newer server, once`() {
        release("bundled", 10)
        launcher().run()
        release("bundled", 11, "crash")
        launcher().run()
        assertEquals(listOf("10 used", "10 used"), history)
        launcher().run()
        assertContains(log.last(), "did not work before")
        assertEquals(3, history.size)
        release("bundled", 12)
        launcher().run()
        assertEquals(listOf("12 tried", "12 used"), history.takeLast(2))
    }

    @Test
    fun `an older package with newer data does not start`() {
        release("bundled", 11)
        launcher().run()
        release("bundled", 10)
        (folder / "launcher" / "11.zip").deleteExisting()
        val error = assertFailsWith<LauncherException> { launcher().run() }
        assertContains(error.message!!, "an older one must not use its data")
        assertEquals(listOf("11 used"), history)
    }

    @Test
    fun `a changed archive does not start`() {
        release("bundled", 10)
        launcher().run()
        (folder / "launcher" / "10.zip").appendText("x")
        assertFailsWith<LauncherException> { launcher().run() }
        assertEquals(listOf("10 used"), history)
    }

    @Test
    fun `the old version starts after its key was removed`() {
        release("bundled", 10, "update")
        val newKey = newKeys()
        release("offered", 11, "crash", key = newKey, keys = keyList(2, newKey))
        launcher().run()
        assertEquals(listOf("10 used", "10 used"), history)
        // The old key is gone for good, also when a package still has the old list.
        release("bundled", 12)
        launcher().run()
        assertContains(log.last(), "No trusted key")
    }

    @Test
    fun `a refused release still removes a key`() {
        release("bundled", 10, "update")
        val newKey = newKeys()
        // The release has the old key's signature, but its list says that this key is gone.
        release("offered", 11, keys = keyList(2, newKey))
        launcher().run()
        assertContains(history.last(), "No trusted key")
        release("bundled", 12)
        launcher().run()
        assertContains(log.last(), "No trusted key")
        assertEquals(listOf("10.zip"), archives())
    }

    @Test
    fun `an answer after the end of the trial is too late`() {
        release("bundled", 10)
        val releases = releases()
        val server =
            ServerProcess.start(
                releases.unpack(releases.take(folder / "bundled", 0)),
                environment(),
                proof = "p".repeat(20),
            )
        try {
            while (!(data / "hub.db").toFile().exists()) Thread.sleep(POLL)
            // The answer comes just after the file. Then it waits for the launcher to read it.
            Thread.sleep(ANSWER)
            assertFalse(server.passesTrial(Duration.ZERO))
            assertTrue(server.passesTrial(1.seconds))
        } finally {
            server.kill()
        }
    }

    @Test
    fun `a server that must finish ends by itself`() {
        release("bundled", 10, "wait")
        val releases = releases()
        val server =
            ServerProcess.start(
                releases.unpack(releases.take(folder / "bundled", 0)),
                environment(),
                proof = null,
            )
        while (!(data / "hub.db").toFile().exists()) Thread.sleep(POLL)
        server.finish()
        assertEquals(ServerNews.Ended(0), server.awaitNews())
    }

    private fun launcher(change: (RunningServer) -> RunningServer = { it }): Launcher {
        val releases = releases()
        val store = folder / "launcher"
        val updates =
            Updates(
                JournalFile(store / "journal", RealDisk),
                HubData(data, store, RealDisk),
                { version, trial ->
                    val proof = if (trial) "p".repeat(20) else null
                    change(ServerProcess.start(releases.unpack(version), environment(), proof))
                },
                newId = { "id" },
            )
        val servers = Servers { version, trial ->
            assertTrue(!trial)
            change(ServerProcess.start(releases.unpack(version), environment(), null))
        }
        return Launcher(
            releases,
            updates,
            servers,
            bundled = folder / "bundled",
            offered = folder / "offered",
            log = log::add,
        )
    }

    private fun releases() =
        Releases.open(folder / "launcher", ReleaseTrust(root.text, launcher = 1))

    private fun environment() = mapOf("FAKE_DATABASE" to (data / "hub.db").toString())

    private fun archives() = (folder / "launcher").listDirectoryEntries("*.zip").map { it.name }

    /** Makes a release whose server behaves as [behaviour] says. */
    private fun release(
        name: String,
        build: Int,
        behaviour: String = "end",
        key: KeyPair = releaseKey,
        keys: String = keyList(1, releaseKey),
    ) {
        val files = (folder / name).createDirectories()
        val classes = System.getProperty("java.class.path")
        val arguments =
            listOf(
                "-cp",
                "\"$classes\"",
                "${LauncherTest::class.java.packageName}.FakeServerKt",
                "$build",
                behaviour,
            )
        val bytes = ByteArrayOutputStream()
        ZipOutputStream(bytes).use {
            it.putNextEntry(ZipEntry("arguments"))
            it.write(arguments.joinToString("\n").encodeToByteArray())
        }
        val archive = bytes.toByteArray()
        val sha256 = HexFormat.of().formatHex(MessageDigest.getInstance("SHA-256").digest(archive))
        (files / "server.zip").writeBytes(archive)
        val text =
            """
            headroom-hub-release 1
            version=1.$build.0
            build=$build
            launcher=1
            size=${archive.size}
            sha256=$sha256
            """
                .trimIndent()
        for ((file, signed) in listOf("release" to key.sign(text), "keys" to root.sign(keys))) {
            (files / "$file.txt").writeBytes(signed.content)
            (files / "$file.txt.sig").writeBytes(signed.signature)
        }
    }

    private companion object {
        const val POLL = 20L
        const val ANSWER = 500L
    }
}
