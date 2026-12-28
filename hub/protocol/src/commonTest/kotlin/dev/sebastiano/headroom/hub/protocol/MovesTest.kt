package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse

class MovesTest {
    private val signIn =
        MovedSignIn(
            kind = MovedSignIn.OAUTH,
            accessToken = "fake-access",
            refreshToken = "fake-refresh",
            extras = mapOf("idToken" to "fake-extra"),
        )

    @Test
    fun `a move comes back as it was`() {
        val account =
            MovedAccount(
                id = "a",
                provider = "zai",
                label = "Z.AI",
                signIn = signIn,
                links = mapOf(SignInRequest.ZCODE to signIn),
                points = listOf(MovedPoint("weekly", at = 1, usedPercent = 2.5)),
                events = listOf(MovedEvent("p", "Pool", MovedEvent.USED, at = 1, attemptKey = "k")),
                attempts = listOf(MovedAttempt("k", "p", at = 1, state = MovedAttempt.OPEN)),
            )
        val sent = MoveRequest(listOf(account))
        assertEquals(sent, HubJson.decodeFromString(HubJson.encodeToString(sent)))
    }

    @Test
    fun `a text for a log never has a token`() {
        val account = MovedAccount("a", "zai", "Z.AI", signIn, mapOf("zcode" to signIn))
        assertFalse("fake-" in MoveRequest(listOf(account)).toString())
    }

    @Test
    fun `an app does not take a new state for one that it knows`() {
        MoveState.entries.forEach { state ->
            val sent = MoveAnswer(state)
            assertEquals(sent, HubJson.decodeFromString(HubJson.encodeToString(sent)))
        }
        assertEquals(MoveAnswer(MoveState.Unknown), HubJson.decodeFromString("""{"state":"new"}"""))
        assertEquals(
            MoveRefusal(MoveProblem.Unknown),
            HubJson.decodeFromString("""{"problem":"new"}"""),
        )
    }

    @Test
    fun `an account from an app that says nothing about old attempts needs a check`() {
        val text =
            """{"id":"a","provider":"zai","label":"Z","signIn":{"kind":"k","accessToken":"t"}}"""
        assertEquals(true, HubJson.decodeFromString<MovedAccount>(text).needsCheck)
    }
}
