package dev.sebastiano.headroom.hub.protocol

import kotlin.test.Test
import kotlin.test.assertEquals

class SignInTest {
    @Test
    fun `an app can read a sign-in from a newer hub`() {
        val text = """{"id":"s","stage":"new","secondsLeft":5,"problem":"new","more":1}"""
        val expected = SignInProgress("s", SignInStage.Unknown, 5, problem = SignInProblem.Unknown)
        assertEquals(expected, HubJson.decodeFromString<SignInProgress>(text))
    }

    @Test
    fun `every stage and problem comes back as it was`() {
        SignInStage.entries.forEach { stage ->
            val sent = SignInProgress("s", stage, secondsLeft = 5)
            assertEquals(sent, HubJson.decodeFromString(HubJson.encodeToString(sent)))
        }
        SignInProblem.entries.forEach { problem ->
            val sent = SignInProgress("s", SignInStage.Failed, 5, problem = problem)
            assertEquals(sent, HubJson.decodeFromString(HubJson.encodeToString(sent)))
        }
    }

    @Test
    fun `a choice without words means another account`() {
        assertEquals(SignInChoice(null, isSure = true), HubJson.decodeFromString("{}"))
    }
}
