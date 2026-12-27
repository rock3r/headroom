package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlinx.serialization.SerializationException

class HubHelloTest {
    private val hello =
        HubHello(
            product = HubProtocol.PRODUCT,
            hubId = "hub-1",
            hubVersion = "1.8.0",
            protocol = ProtocolVersion(major = 2, minor = 3),
            canUpdate = true,
        )

    @Test
    fun `the same version connects`() {
        assertEquals(HelloCheck.Compatible, hello.check(ProtocolVersion(2, 3), "hub-1"))
    }

    @Test
    fun `a hub with a newer minor version connects`() {
        assertEquals(HelloCheck.Compatible, hello.check(ProtocolVersion(2, 0), "hub-1"))
    }

    @Test
    fun `a hub below the minor version that the app needs is too old`() {
        assertEquals(HelloCheck.HubTooOld, hello.check(ProtocolVersion(2, 4), "hub-1"))
    }

    @Test
    fun `a hub with a lower major version is too old whatever its minor version`() {
        assertEquals(HelloCheck.HubTooOld, hello.check(ProtocolVersion(3, 0), "hub-1"))
    }

    @Test
    fun `a hub with a higher major version needs a newer app whatever its minor version`() {
        assertEquals(HelloCheck.AppTooOld, hello.check(ProtocolVersion(1, 9), "hub-1"))
    }

    @Test
    fun `another hub at the same address is refused before its version counts`() {
        assertEquals(HelloCheck.OtherHub, hello.check(ProtocolVersion(1, 0), "hub-2"))
    }

    @Test
    fun `before pairing any hub will do`() {
        assertEquals(HelloCheck.Compatible, hello.check(ProtocolVersion(2, 3), pairedHubId = null))
    }

    @Test
    fun `something that is not a hub is refused`() {
        val other = hello.copy(product = "something-else")
        assertEquals(HelloCheck.NotAHub, other.check(ProtocolVersion(2, 3), "hub-1"))
    }

    @Test
    fun `an answer without a required field is an error`() {
        assertFailsWith<SerializationException> {
            HubJson.decodeFromString<HubHello>("""{"product":"headroom-hub"}""")
        }
    }
}
