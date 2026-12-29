package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class PairingTest {
    @Test
    fun `messages of protocol 1 point 0`() {
        val request = """{"code":"$CODE","deviceName":"Studio"}"""
        assertEquals(PairRequest(CODE, "Studio"), HubJson.decodeFromString(request))
        val readOnly = """{"code":"$CODE","deviceName":"Dial","readOnly":true}"""
        assertEquals(PairRequest(CODE, "Dial", readOnly = true), HubJson.decodeFromString(readOnly))
        assertEquals(readOnly, HubJson.encodeToString(PairRequest(CODE, "Dial", readOnly = true)))

        val answer = """{"token":"t","deviceName":"Studio 2","secondsToConfirm":600}"""
        assertEquals(PairAnswer("t", "Studio 2", 600), HubJson.decodeFromString(answer))
        assertEquals(answer, HubJson.encodeToString(PairAnswer("t", "Studio 2", 600)))

        val number = """{"number":"012345"}"""
        assertEquals(NumberRequest("012345"), HubJson.decodeFromString(number))
        assertEquals(number, HubJson.encodeToString(NumberRequest("012345")))

        val result = """{"correct":false,"triesLeft":2}"""
        assertEquals(NumberAnswer(false, 2), HubJson.decodeFromString(result))
        assertEquals(result, HubJson.encodeToString(NumberAnswer(false, 2)))

        val device = """{"name":"Studio","paired":false}"""
        assertEquals(HubDevice("Studio", false), HubJson.decodeFromString(device))
        val display = """{"name":"Dial","paired":true,"readOnly":true}"""
        assertEquals(HubDevice("Dial", true, readOnly = true), HubJson.decodeFromString(display))
        assertEquals(display, HubJson.encodeToString(HubDevice("Dial", true, readOnly = true)))

        mapOf(
                "unknown" to PairRefusal.UnknownCode,
                "expired" to PairRefusal.ExpiredCode,
                "used" to PairRefusal.UsedCode,
            )
            .forEach { (name, reason) ->
                val json = """{"reason":"$name"}"""
                assertEquals(PairRefused(reason), HubJson.decodeFromString(json))
                assertEquals(json, HubJson.encodeToString(PairRefused(reason)))
            }
    }

    @Test
    fun `a reason from a later hub counts as an unknown code`() {
        val later = HubJson.decodeFromString<PairRefused>("""{"reason":"full"}""")
        assertEquals(PairRefusal.UnknownCode, later.reason)
    }

    @Test
    fun `nothing prints a code or a token or a number`() {
        assertEquals(false, CODE in PairRequest(CODE, "Studio").toString())
        assertEquals(false, "secret" in PairAnswer("secret", "Studio", 600).toString())
        assertEquals(false, "012345" in NumberRequest("012345").toString())
    }
}
