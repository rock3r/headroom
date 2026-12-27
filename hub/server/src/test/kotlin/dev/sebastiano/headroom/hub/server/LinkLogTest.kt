package dev.sebastiano.headroom.hub.server

import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class LinkLogTest {
    private val code = LogCode(FakeClock())

    @Test
    fun `each address has a complete link on its own line`() {
        val text = textFor("hub.local", "192.168.1.20", "[fd00::1]")
        listOf("hub.local", "192.168.1.20", "[fd00::1]").forEach {
            assertContains(text.lines(), "  https://$it:8750/setup#${code.text}")
        }
        assertContains(text, "The code is ${code.text}.")
    }

    @Test
    fun `the first setup shows no address that it would refuse`() {
        val text = textFor("hub.example.com", "8.8.8.8", "10.0.0.2")
        assertFalse("example" in text)
        assertFalse("8.8.8.8" in text)
        assertContains(text, "https://10.0.0.2:8750/setup#")
    }

    @Test
    fun `without an address there is only the code`() {
        val text = textFor("hub.example.com")
        assertFalse("#" in text)
        assertContains(text, code.text)
    }

    @Test
    fun `a new password can come from any address of the hub`() {
        assertEquals(
            1,
            linkText(LogLink.NewPassword, listOf("hub.example.com"), 443, code).lines().count {
                it == "  https://hub.example.com:443/reset-password#${code.text}"
            },
        )
    }

    private fun textFor(vararg addresses: String): String {
        val config = HubConfig(Path.of("data"), Path.of("key"), "127.0.0.1", 0, addresses.toSet())
        val hosts = config.linkHosts() - "127.0.0.1"
        return linkText(LogLink.Setup, hosts, HubConfig.DEFAULT_PORT, code)
    }
}
