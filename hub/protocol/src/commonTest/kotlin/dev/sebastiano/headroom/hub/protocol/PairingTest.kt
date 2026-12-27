package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotEquals
import kotlin.test.assertTrue

class PairingTest {
    private val nonce = "00112233445566778899aabbccddeeff"

    @Test
    fun `both sides get the same number and it can never change`() {
        // Calculated with Python's hashlib, so not with the code that this tests.
        assertEquals("340370", pairingNumber("hub-1", FINGERPRINT, CODE, nonce))
    }

    @Test
    fun `each part changes the number`() {
        val number = pairingNumber("hub-1", FINGERPRINT, CODE, nonce)
        val others =
            listOf(
                pairingNumber("hub-2", FINGERPRINT, CODE, nonce),
                pairingNumber("hub-1", FINGERPRINT.reversed(), CODE, nonce),
                pairingNumber("hub-1", FINGERPRINT, CODE.reversed(), nonce),
                pairingNumber("hub-1", FINGERPRINT, CODE, nonce.reversed()),
            )
        others.forEach { assertNotEquals(number, it) }
    }

    @Test
    fun `a number always has six digits`() {
        repeat(200) {
            val number = pairingNumber("hub-$it", FINGERPRINT, CODE, nonce)
            assertTrue(Regex("[0-9]{6}").matches(number), number)
        }
    }

    @Test
    fun `messages of protocol 1 point 0`() {
        val request = """{"code":"$CODE","deviceName":"Studio","nonce":"$nonce"}"""
        assertEquals(PairRequest(CODE, "Studio", nonce), HubJson.decodeFromString(request))
        assertEquals(request, HubJson.encodeToString(PairRequest(CODE, "Studio", nonce)))

        val answer = """{"token":"t","secondsToApprove":600}"""
        assertEquals(PairAnswer("t", 600), HubJson.decodeFromString(answer))
        assertEquals(answer, HubJson.encodeToString(PairAnswer("t", 600)))

        val device = """{"name":"Studio","approved":false}"""
        assertEquals(HubDevice("Studio", false), HubJson.decodeFromString(device))
        assertEquals(device, HubJson.encodeToString(HubDevice("Studio", false)))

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
    fun `nothing prints the code or the token`() {
        assertEquals(false, CODE in PairRequest(CODE, "Studio", nonce).toString())
        assertEquals(false, "secret" in PairAnswer("secret", 600).toString())
    }
}
