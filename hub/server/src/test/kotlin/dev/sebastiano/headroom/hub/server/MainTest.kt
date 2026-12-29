package dev.sebastiano.headroom.hub.server

import java.net.ConnectException
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.Timeout
import org.junit.jupiter.api.io.TempDir

/** Runs the hub as a program of its own, as a host does. */
@Timeout(value = 60, unit = TimeUnit.SECONDS)
class MainTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `keeps running until the host stops it`() {
        saveKey()
        val hub = run(mapOf(HubConfig.KEY_FILE to "${temp.resolve("key")}"))
        try {
            val ready = hub.inputReader().lineSequence().first { "ready on port" in it }
            // A hub that ends by itself first stops its server, which takes about two seconds.
            assertFalse(hub.waitFor(6, TimeUnit.SECONDS), "The hub ended after: $ready")
        } finally {
            hub.destroy()
        }
        assertTrue(hub.waitFor(20, TimeUnit.SECONDS), "The hub did not stop")
    }

    @Test
    fun `stays closed in a trial until the launcher opens it`() {
        val port = freePort()
        val hub = runForLauncher(port)
        try {
            hub.tell("trial 1234")
            // Only this line goes to the launcher. The log goes to the other output.
            assertEquals("tested 1234", hub.inputReader().readLine())
            assertFailsWith<ConnectException> { Socket("127.0.0.1", port).close() }
            hub.tell("open")
            hub.awaitLog("ready on port $port")
            Socket("127.0.0.1", port).close()
            hub.tell("finish")
            assertTrue(hub.waitFor(20, TimeUnit.SECONDS), "The hub did not finish")
            assertEquals(0, hub.exitValue())
        } finally {
            hub.destroyForcibly()
        }
    }

    @Test
    fun `ends when the launcher is gone`() {
        for (first in listOf("trial 1234", "start")) {
            val hub = runForLauncher(freePort())
            try {
                hub.tell(first)
                if (first == "start") {
                    hub.awaitLog("ready on port")
                } else {
                    hub.inputReader().readLine()
                }
                hub.outputWriter().close()
                assertTrue(hub.waitFor(20, TimeUnit.SECONDS), "The hub did not end after $first")
            } finally {
                hub.destroyForcibly()
            }
        }
    }

    @Test
    fun `leaves the data alone when its launcher is already gone`() {
        // This process has started the hub, so the launcher with that number is not there.
        val hub = runForLauncher(freePort(), launcher = Long.MAX_VALUE)
        try {
            hub.tell("trial 1234")
            assertTrue(hub.waitFor(20, TimeUnit.SECONDS), "The hub did not end")
            assertEquals(1, hub.exitValue())
            assertFalse(Files.exists(temp.resolve("data/hub.db")))
        } finally {
            hub.destroyForcibly()
        }
    }

    private fun runForLauncher(
        port: Int,
        launcher: Long = ProcessHandle.current().pid(),
    ): Process {
        saveKey()
        val environment =
            mapOf(
                HubConfig.KEY_FILE to "${temp.resolve("key")}",
                HubConfig.PORT to "$port",
                "HEADROOM_HUB_LAUNCHER" to "$launcher",
            )
        return run(environment, oneOutput = false)
    }

    private fun Process.tell(line: String) {
        outputWriter().write("$line\n")
        outputWriter().flush()
    }

    private fun Process.awaitLog(text: String) {
        val log = StringBuilder()
        while (text !in log) log.appendLine(errorReader().readLine() ?: error("It ended:\n$log"))
    }

    private fun saveKey() {
        val key = Base64.getEncoder().encodeToString(ByteArray(MASTER_KEY_BYTES) { 1 })
        Files.writeString(temp.resolve("key"), key)
    }

    @Test
    fun `ends with an error and says what to do when it cannot start`() {
        val hub = run(emptyMap())
        val output = hub.inputReader().readText()
        assertEquals(1, hub.waitFor())
        assertTrue(HubConfig.KEY_FILE in output, output)
        assertFalse("\tat " in output, output)
    }

    private fun run(environment: Map<String, String>, oneOutput: Boolean = true): Process =
        ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                "dev.sebastiano.headroom.hub.server.MainKt",
            )
            .redirectErrorStream(oneOutput)
            .apply {
                environment().keys.removeIf { it.startsWith("HEADROOM_HUB") }
                environment() += mapOf(HubConfig.DATA to "${temp.resolve("data")}")
                environment() +=
                    mapOf(HubConfig.HOST to "127.0.0.1", HubConfig.PORT to "${freePort()}")
                environment() += environment
            }
            .start()
}

/** Free on exactly this address. Another program can have a port there that is free elsewhere. */
internal fun freePort(): Int =
    ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
