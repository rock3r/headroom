package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull

class PairingLinkTest {
    private val link =
        PairingLink(
            hubId = "3f2a-1",
            addresses = listOf(HubAddress("192.168.1.5", 8750), HubAddress("hub.local", 443)),
            code = CODE,
            fingerprint = FINGERPRINT,
        )

    @Test
    fun `a link that a hub made is read back as it was`() {
        assertEquals(link, PairingLink.parse(link.text))
        val ipv6 = link.copy(addresses = listOf(HubAddress("fd12:3456::1", 8750)))
        assertEquals(ipv6, PairingLink.parse(ipv6.text))
    }

    @Test
    fun `the text of protocol 1`() {
        val saved =
            "headroom://hub?id=3f2a-1&at=192.168.1.5:8750&at=hub.local:443&code=$CODE&cert=$FINGERPRINT"
        assertEquals(saved, link.text)
        assertEquals(link, PairingLink.parse(saved))
    }

    @Test
    fun `space and line breaks from a copy do not matter`() {
        val text = link.text
        val lines = listOf("", text.take(40) + "  ", "  " + text.drop(40), "")
        assertEquals(link, PairingLink.parse(lines.joinToString("\r\n")))
    }

    @Test
    fun `fields that a later version adds are ignored`() {
        assertEquals(link, PairingLink.parse(link.text + "&new=1"))
    }

    @Test
    fun `addresses that the app cannot use are left out`() {
        val more = link.text.replace("&code=", "&at=hub.example.com:8750&at=10.0.0.1:0&code=")
        assertEquals(link, PairingLink.parse(more))
        assertNull(PairingLink.parse(link.text.replace(Regex("&at=[^&]*"), "&at=evil.example:1")))
    }

    @Test
    fun `anything else is not a pairing link`() {
        listOf(
                "",
                "hello",
                "https://192.168.1.5:8750/",
                "headroom://signed-in",
                link.text.replace("headroom:", "https:"),
                link.text.replace("//hub", "//account"),
                link.text.replace("id=3f2a-1&", ""),
                link.text.replace("3f2a-1", "a%0Ab"),
                link.text.replace(CODE, CODE.dropLast(1)),
                link.text.replace(FINGERPRINT, FINGERPRINT.replace('a', 'x')),
                link.text + "&code=$CODE",
                link.text + "&cert=%",
                link.text + "&at=10.0.0.1:1".repeat(20),
            )
            .forEach { assertNull(PairingLink.parse(it), it) }
    }

    @Test
    fun `a link must be complete to be made`() {
        assertFailsWith<IllegalArgumentException> { link.copy(addresses = emptyList()) }
        assertFailsWith<IllegalArgumentException> { link.copy(code = "short") }
    }

    @Test
    fun `it does not show its code by accident`() {
        assertEquals(false, CODE in link.toString())
    }

    @Test
    fun `only IP addresses and local names work on a Mac`() {
        listOf("192.168.1.5", "100.71.1.2", "::1", "fd12::1", "localhost", "my-hub.local").forEach {
            assertEquals(true, HubAddress.isSupported(it), it)
        }
        listOf(
                "",
                "hub",
                "hub.lan",
                "example.com",
                "a.ts.net",
                "1.2.3",
                "1.2.3.256",
                ".local",
                "a b.local",
            )
            .forEach { assertEquals(false, HubAddress.isSupported(it), it) }
    }

    @Test
    fun `an address is written as in a browser`() {
        assertEquals("192.168.1.5:8750", HubAddress("192.168.1.5", 8750).toString())
        assertEquals("[fd12::1]:8750", HubAddress("fd12::1", 8750).toString())
    }
}

internal const val CODE = "0123456789abcdef0123456789abcdef"
internal const val FINGERPRINT = "a1b2c3d4e5f60718293a4b5c6d7e8f90a1b2c3d4e5f60718293a4b5c6d7e8f90"
