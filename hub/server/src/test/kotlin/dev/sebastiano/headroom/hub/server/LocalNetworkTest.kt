package dev.sebastiano.headroom.hub.server

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class LocalNetworkTest {
    @Test
    fun `knows the addresses of a local network and of tailscale`() {
        listOf(
                "127.0.0.1",
                "10.1.2.3",
                "172.16.0.1",
                "172.31.255.255",
                "192.168.1.2",
                "169.254.1.1",
                "100.64.0.1",
                "100.127.255.255",
                "::1",
                "fe80::1%en0",
                "fd7a:115c:a1e0::1",
                "::ffff:192.168.1.2",
            )
            .forEach { assertTrue(isLocalAddress(it), it) }
    }

    @Test
    fun `refuses public addresses and text that is not an address`() {
        listOf(
                "8.8.8.8",
                "172.32.0.1",
                "100.128.0.1",
                "192.169.1.1",
                "2001:4860:4860::8888",
                "::ffff:8.8.8.8",
                "0.0.0.0",
                "::",
                "999.1.1.1",
                "10.1",
                "localhost",
                "",
            )
            .forEach { assertFalse(isLocalAddress(it), it) }
    }

    @Test
    fun `accepts only names that exist in a local network`() {
        listOf("localhost", "hub", "hub.local", "hub.lan", "hub.home.arpa", "hub.tail1.ts.net")
            .forEach { assertTrue(isLocalHost(it), it) }
        listOf("hub.example.com", "8.8.8.8", "evil.com.", "a b", "").forEach {
            assertFalse(isLocalHost(it), it)
        }
    }

    @Test
    fun `reads the host without its port`() {
        assertEquals("192.168.1.2", hostName("192.168.1.2:8750"))
        assertEquals("hub.local", hostName("Hub.Local."))
        assertEquals("fd00::1", hostName("[fd00::1]:8750"))
        assertEquals("", hostName(""))
    }
}
