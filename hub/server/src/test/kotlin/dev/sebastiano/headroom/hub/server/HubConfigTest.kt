package dev.sebastiano.headroom.hub.server

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith

class HubConfigTest {
    @Test
    fun `reads the hub's own variables`() {
        val config =
            HubConfig.from(
                mapOf(
                    "HEADROOM_HUB_DATA" to "/data",
                    "HEADROOM_HUB_KEY_FILE" to "/run/key",
                    "HEADROOM_HUB_HOST" to "192.168.1.2",
                    "HEADROOM_HUB_PORT" to "9000",
                    "HEADROOM_HUB_ADDRESSES" to "Hub.example, 192.168.1.9 ,",
                ),
            )
        assertEquals(
            HubConfig(
                dataFolder = Path.of("/data"),
                keyFile = Path.of("/run/key"),
                host = "192.168.1.2",
                port = 9000,
                addresses = setOf("hub.example", "192.168.1.9"),
            ),
            config,
        )
    }

    @Test
    fun `uses the folders that systemd gives a service`() {
        val config =
            HubConfig.from(
                mapOf("STATE_DIRECTORY" to "/var/lib/hub", "CREDENTIALS_DIRECTORY" to "/run/c"),
            )
        assertEquals(Path.of("/var/lib/hub"), config.dataFolder)
        assertEquals(Path.of("/run/c/headroom-hub-key"), config.keyFile)
        assertEquals(HubConfig.DEFAULT_PORT, config.port)
    }

    @Test
    fun `does not start without a folder a key or a real port`() {
        val good = mapOf("HEADROOM_HUB_DATA" to "/data", "HEADROOM_HUB_KEY_FILE" to "/key")
        listOf(
                good - "HEADROOM_HUB_DATA",
                good - "HEADROOM_HUB_KEY_FILE",
                good + ("HEADROOM_HUB_PORT" to "0"),
                good + ("HEADROOM_HUB_PORT" to "https"),
            )
            .forEach { assertFailsWith<HubStartException> { HubConfig.from(it) } }
    }
}
