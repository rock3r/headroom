package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

/** Like [SavedMessagesTest]: never change the messages here. */
class ResetsTest {
    @Test
    fun `attempt of protocol 1 point 0`() {
        val saved =
            """{"key":"k","poolId":"p","poolLabel":"P","state":"unconfirmed","at":1,""" +
                """"expiresAt":2,"isAutomatic":false,"answer":"signInAgain",""" +
                """"can":["check","close"]}"""
        val attempt =
            LiveAttempt(
                key = "k",
                poolId = "p",
                poolLabel = "P",
                state = LiveAttemptState.Unconfirmed,
                at = 1,
                expiresAt = 2,
                answer = LiveAttemptAnswer.SignInAgain,
                can = setOf(LiveAttemptAction.CHECK, LiveAttemptAction.CLOSE),
            )
        assertEquals(attempt, HubJson.decodeFromString<LiveAttempt>(saved))
        assertEquals(saved, HubJson.encodeToString(attempt))
    }

    @Test
    fun `an older app reads what it does not know as the careful value`() {
        val text =
            """{"key":"k","poolId":"p","poolLabel":"P","state":"new","at":1,"answer":"new"}"""
        val read = HubJson.decodeFromString<LiveAttempt>(text)
        assertEquals(LiveAttemptState.Unconfirmed, read.state)
        assertEquals(LiveAttemptAnswer.Unknown, read.answer)
        val refusal = HubJson.decodeFromString<ResetRefusal>("""{"reason":"new"}""")
        assertEquals(ResetRefusalReason.Unknown, refusal.reason)
    }

    @Test
    fun `every state and reason comes back as it was`() {
        LiveAttemptState.entries.forEach {
            assertEquals(it, HubJson.decodeFromString(HubJson.encodeToString(it)))
        }
        LiveAttemptAnswer.entries.forEach {
            assertEquals(it, HubJson.decodeFromString(HubJson.encodeToString(it)))
        }
        ResetRefusalReason.entries.forEach {
            assertEquals(it, HubJson.decodeFromString(HubJson.encodeToString(it)))
        }
    }
}
