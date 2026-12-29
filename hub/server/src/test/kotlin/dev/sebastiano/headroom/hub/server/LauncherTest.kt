package dev.sebastiano.headroom.hub.server

import com.sun.net.httpserver.HttpServer
import dev.sebastiano.headroom.hub.protocol.HubLivePaths
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.LiveError
import dev.sebastiano.headroom.hub.protocol.LiveState
import java.net.InetSocketAddress
import java.nio.file.Path
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.MessageDigest
import java.security.Signature
import java.util.Base64
import java.util.concurrent.TimeUnit
import java.util.zip.Deflater
import java.util.zip.ZipEntry
import java.util.zip.ZipFile
import java.util.zip.ZipOutputStream
import kotlin.io.path.createDirectories
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.inputStream
import kotlin.io.path.outputStream
import kotlin.io.path.readBytes
import kotlin.io.path.readText
import kotlin.io.path.writeBytes
import kotlin.io.path.writeText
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

    /** What the hub of [run] has written until now. */
    private val log = StringBuffer()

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
    fun `downloads a new version when the owner wants it, and goes back from a broken one`() {
        val web = HttpServer.create(InetSocketAddress("127.0.0.1", 0), 0)
        web.createContext("/") { call ->
            val file = temp.resolve("web").resolve(call.requestURI.path.removePrefix("/"))
            call.sendResponseHeaders(200, file.fileSize())
            call.responseBody.use { file.inputStream().use { input -> input.copyTo(it) } }
        }
        web.start()
        try {
            val address = "http://127.0.0.1:${web.address.port}/"
            release(build = 1, archive = realArchive(1, address))
            release(build = 2, archive = realArchive(2, address), place = "web")
            run {
                val browser = HubClient(port)
                val code = Regex("/setup#(\\S+)").find(awaitLog("/setup#"))!!.groupValues[1]
                browser.post("/setup", setupForm(code))
                assertContains(hello(), "1.1.0")
                browser.post("/version", emptyMap(), browser.session())
                awaitLog("Version 1.2.0 is installed.")
                awaitLog("Headroom Hub 1.2.0 is ready")
                assertContains(hello(), "1.2.0")

                release(build = 3, archive = brokenArchive(), place = "web")
                browser.post("/version", emptyMap(), browser.session())
                awaitLog("Version 1.3.0 did not work. Version 1.2.0 starts again.")
                awaitLog("Headroom Hub 1.2.0 is ready", times = 2)
                val page = browser.get("/version", *browser.session().toList().toTypedArray())
                assertContains(page.body(), "Version 1.3.0 did not work here")
            }
        } finally {
            web.stop(0)
        }
    }

    @Test
    fun `accounts and devices survive an update and a rollback`() {
        lateinit var device: String
        lateinit var before: LiveState
        withHub(temp, providers = FakeProviders().access) { hub ->
            val owner = Owner(hub, HubClient(hub.port).setUp(hub))
            device = owner.connect()
            owner.addKey(API_KEY)
            before = owner.stream(device).next { it.accounts.singleOrNull()?.quota != null }
        }
        fun assertSameHub() {
            val events =
                Events(
                    HubClient(port).lines(HubLivePaths.EVENTS, "Authorization" to "Bearer $device"),
                )
            HubClient(port)
                .postJson(HubLivePaths.REFRESH, "{}", "Authorization" to "Bearer $device")
            // The test lets no request out.
            val account =
                events.next { it.accounts.single().error == LiveError.Network }.accounts.single()
            assertEquals(before.accounts.single().id, account.id)
            assertEquals(before.accounts.single().quota, account.quota)
        }
        release(build = 1)
        run { assertSameHub() }
        release(build = 2)
        assertContains(run { assertSameHub() }, "Version 1.2.0 is installed.")
        release(build = 3, archive = brokenArchive())
        val log = run { assertSameHub() }
        assertContains(log, "Version 1.3.0 did not work. Version 1.2.0 starts again.")
        assertFalse(API_KEY in log)

        // An account without an error shows that the hub could still read the saved key.
        withHub(temp, providers = FakeProviders().access) { hub ->
            val owner = Owner(hub, HubClient(hub.port).signIn(PASSWORD).sessionCookie()!!)
            val events = owner.stream(device)
            assertEquals(LiveError.Network, events.next { true }.accounts.single().error)
            HubClient(hub.port)
                .postJson(HubLivePaths.REFRESH, "{}", "Authorization" to "Bearer $device")
            events.next { it.accounts.single().error == null }
        }
    }

    private fun hello() = HubClient(port).get(HubProtocol.HELLO_PATH).body()

    /** Each start of the hub ends all sessions. */
    private fun HubClient.session() = mapOf("Cookie" to signIn(PASSWORD).sessionCookie()!!)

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
        log.setLength(0)
        val reader =
            Thread.ofVirtual().start { process.errorReader().forEachLine { log.append("$it\n") } }
        try {
            awaitLog("ready on port")
            whileReady()
        } finally {
            process.destroy()
        }
        assertTrue(process.waitFor(30, TimeUnit.SECONDS), "The hub did not stop")
        assertTrue(process.toHandle().descendants().toList().isEmpty())
        reader.join()
        return log.toString()
    }

    /** Waits for [text] in the log, and returns the log until now. */
    private fun awaitLog(text: String, times: Int = 1): String {
        val end = System.nanoTime() + TimeUnit.SECONDS.toNanos(60)
        while (log.windowed(text.length).count { it == text } < times) {
            check(System.nanoTime() < end) { "There is no $text in the log:\n$log" }
            Thread.sleep(50)
        }
        return log.toString()
    }

    private fun start(): Process =
        ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                "dev.sebastiano.headroom.hub.launcher.MainKt",
                "package",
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
                        // Nothing listens there, so no test can reach a real provider.
                        "JAVA_TOOL_OPTIONS" to "-Dhttps.proxyHost=127.0.0.1 -Dhttps.proxyPort=1",
                    )
            }
            .start()

    private fun release(
        build: Int,
        archive: Path = releasedArchive,
        place: String = "package/release",
    ) {
        val folder = temp.resolve(place).createDirectories()
        temp
            .resolve("package/root.txt")
            .writeText(Base64.getEncoder().encodeToString(root.public.encoded) + "\n")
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

    private val releasedArchive = Path.of(System.getProperty("headroom.hub.archive"))

    /** The released archive, with another version and with the [releases] of this test. */
    private fun realArchive(build: Int, releases: String): Path {
        val file = temp.resolve("$build.zip")
        ZipOutputStream(file.outputStream()).use { target ->
            target.setLevel(Deflater.NO_COMPRESSION)
            ZipFile(releasedArchive.toFile()).use { source ->
                for (entry in source.entries()) {
                    target.putNextEntry(ZipEntry(entry.name))
                    val bytes = source.getInputStream(entry).readBytes()
                    if (entry.name != "arguments") {
                        target.write(bytes)
                        continue
                    }
                    val arguments = bytes.decodeToString().replace("lib/*", "other:lib/*")
                    assertContains(arguments, "other:")
                    target.write(
                        "-Dheadroom.hub.releases=$releases\n$arguments".encodeToByteArray(),
                    )
                }
            }
            target.putNextEntry(ZipEntry("other/hub.properties"))
            target.write("version=1.$build.0\nbuild=$build\n".encodeToByteArray())
        }
        return file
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
