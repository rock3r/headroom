package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.SignInChoice
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.flow.toList
import kotlinx.coroutines.test.runTest

class NetworkHubConnectionTest {
    @Test
    fun `each state arrives also when the client reads on another thread`() = runTest {
        val states = listOf(state(1), state(2))
        val text = states.joinToString("") { "data: ${HubJson.encodeToString(it)}\n\n" }
        val connection =
            NetworkHubConnection(HubAddress("hub.local", 8750)) { _, configure ->
                HttpClient(MockEngine { respond(text) }) { configure() }
            }
        val answers = connection.use { it.live("token").toList() }
        assertEquals(states.map { HubAnswer.Ok(it) } + HubAnswer.Unreachable, answers)
    }

    @Test
    fun `a hub that does not know the device sends no state`() = runTest {
        val connection =
            NetworkHubConnection(HubAddress("hub.local", 8750)) { _, configure ->
                HttpClient(MockEngine { respond("", HttpStatusCode.Unauthorized) }) { configure() }
            }
        assertEquals(listOf(HubAnswer.UnknownDevice), connection.use { it.live("token").toList() })
    }

    @Test
    fun `each step of a sign-in goes to its own address`() = runTest {
        val seen = mutableListOf<String>()
        val progress = SignInProgress("s", SignInStage.Working, secondsLeft = 5)
        val connection =
            NetworkHubConnection(HubAddress("hub.local", 8750)) { _, configure ->
                val engine = MockEngine { request ->
                    seen += "${request.method.value} ${request.url.encodedPath}"
                    when (request.method) {
                        HttpMethod.Delete -> respond("", HttpStatusCode.NoContent)
                        else -> respond(HubJson.encodeToString(progress))
                    }
                }
                HttpClient(engine) { configure() }
            }
        val steps =
            listOf(
                HubSignInRequest.Start(SignInRequest("claude")),
                HubSignInRequest.Look("s"),
                HubSignInRequest.Prove("s", "secret"),
                HubSignInRequest.Choose("s", SignInChoice()),
                HubSignInRequest.End("s"),
            )
        val answers = connection.use { open -> steps.map { open.signIn("token", it) } }
        assertEquals(List(4) { HubAnswer.Ok(progress) } + HubAnswer.Ok(null), answers)
        val expected =
            listOf(
                "POST /v1/sign-ins",
                "GET /v1/sign-ins/s",
                "POST /v1/sign-ins/s/proof",
                "POST /v1/sign-ins/s/choice",
                "DELETE /v1/sign-ins/s",
            )
        assertEquals(expected, seen)
        assertFalse("secret" in steps.toString())
    }

    @Test
    fun `a sign-in that the hub does not have is over`() = runTest {
        val connection =
            NetworkHubConnection(HubAddress("hub.local", 8750)) { _, configure ->
                HttpClient(MockEngine { respond("", HttpStatusCode.NotFound) }) { configure() }
            }
        val answer = connection.use { it.signIn("token", HubSignInRequest.Look("s")) }
        assertEquals(HubAnswer.Ok(null), answer)
    }

    private fun state(number: Long) =
        LiveState(number, emptyList(), LiveSettings(15, keepLongHistory = true))
}
