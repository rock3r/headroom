package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Messages exactly as a hub of each protocol version sends them. Apps and hubs of any age must read
 * these, so add messages for a new version, and never change the ones that are here.
 */
class SavedMessagesTest {
    @Test
    fun `hello of protocol 1 point 0`() {
        val saved =
            """{"product":"headroom-hub","hubId":"3f2a","hubVersion":"1.8.0",""" +
                """"protocol":{"major":1,"minor":0},"canUpdate":false}"""
        val hello =
            HubHello(
                product = "headroom-hub",
                hubId = "3f2a",
                hubVersion = "1.8.0",
                protocol = ProtocolVersion(1, 0),
                canUpdate = false,
            )
        assertEquals(hello, HubJson.decodeFromString<HubHello>(saved))
        assertEquals(saved, HubJson.encodeToString(hello))
    }

    @Test
    fun `update states of protocol 1 point 0`() {
        val saved =
            mapOf(
                "idle" to HubUpdateState.Idle,
                "downloading" to HubUpdateState.Downloading,
                "waiting" to HubUpdateState.Waiting,
                "restarting" to HubUpdateState.Restarting,
                "failed" to HubUpdateState.Failed,
            )
        saved.forEach { (name, state) ->
            val json = """{"state":"$name","targetVersion":"1.9.0","message":"Text"}"""
            val update = HubUpdate(state, targetVersion = "1.9.0", message = "Text")
            assertEquals(update, HubJson.decodeFromString<HubUpdate>(json))
            assertEquals(json, HubJson.encodeToString(update))
        }
    }

    @Test
    fun `fields that a later version adds are ignored`() {
        val later =
            """{"product":"headroom-hub","hubId":"3f2a","hubVersion":"9.0.0","new":[1],""" +
                """"protocol":{"major":1,"minor":7,"patch":2},"canUpdate":true}"""
        val hello = HubJson.decodeFromString<HubHello>(later)
        assertEquals(ProtocolVersion(1, 7), hello.protocol)
    }

    @Test
    fun `addresses and names that can never change`() {
        assertEquals("headroom-hub", HubProtocol.PRODUCT)
        assertEquals("/hello", HubProtocol.HELLO_PATH)
        assertEquals("/update", HubProtocol.UPDATE_PATH)
    }
}
