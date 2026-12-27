package dev.sebastiano.headroom.hub.server

import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import org.junit.jupiter.api.io.TempDir

/** Runs the hub as a program of its own, as a host does. */
class MainTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `keeps running until the host stops it`() {
        val key = Base64.getEncoder().encodeToString(ByteArray(MASTER_KEY_BYTES) { 1 })
        Files.writeString(temp.resolve("key"), key)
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
    fun `ends with an error and says what to do when it cannot start`() {
        val hub = run(emptyMap())
        val output = hub.inputReader().readText()
        assertEquals(1, hub.waitFor())
        assertTrue(HubConfig.KEY_FILE in output, output)
        assertFalse("\tat " in output, output)
    }

    private fun run(environment: Map<String, String>): Process =
        ProcessBuilder(
                Path.of(System.getProperty("java.home"), "bin", "java").toString(),
                "-cp",
                System.getProperty("java.class.path"),
                "dev.sebastiano.headroom.hub.server.MainKt",
            )
            .redirectErrorStream(true)
            .apply {
                environment().keys.removeIf { it.startsWith("HEADROOM_HUB") }
                environment() += mapOf(HubConfig.DATA to "${temp.resolve("data")}")
                environment() += mapOf(HubConfig.HOST to "127.0.0.1", HubConfig.PORT to freePort())
                environment() += environment
            }
            .start()

    private fun freePort(): String = ServerSocket(0).use { it.localPort }.toString()
}
