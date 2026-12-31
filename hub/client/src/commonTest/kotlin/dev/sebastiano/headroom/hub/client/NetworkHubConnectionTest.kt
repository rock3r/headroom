package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import dev.sebastiano.headroom.hub.protocol.LiveAsk
import dev.sebastiano.headroom.hub.protocol.LiveAskAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttempt
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.SignInChoice
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.hub.protocol.UseReset
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.MockRequestHandleScope
import io.ktor.client.engine.mock.respond
import io.ktor.client.request.HttpRequestData
import io.ktor.client.request.HttpResponseData
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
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
    fun `only an answer of the hub itself counts outside`() = runTest {
        val access = OutsideAccess("hub.example.com", "the id", "the secret")
        var hubId: String? = "hub-1"
        val connection =
            NetworkHubConnection(access.address, isOutside = true) { _, configure ->
                val engine = MockEngine { request ->
                    assertEquals("the id", request.headers["CF-Access-Client-Id"])
                    assertEquals("the secret", request.headers["CF-Access-Client-Secret"])
                    val headers = hubId?.let { headersOf("Headroom-Hub", it) } ?: headersOf()
                    respond("", HttpStatusCode.Unauthorized, headers)
                }
                HttpClient(engine) {
                    configure()
                    goThrough(access, "hub-1")
                }
            }
        connection.use {
            assertEquals(HubAnswer.UnknownDevice, it.device("token"))
            // Cloudflare Access, a hotel's sign-in page, or another hub.
            for (other in listOf(null, "hub-2")) {
                hubId = other
                assertEquals(HubAnswer.Unreachable, it.device("token"))
                assertEquals(listOf(HubAnswer.Unreachable), it.live("token").toList())
                assertEquals(HubAnswer.Unreachable, it.send("token", HubRequest.Refresh(null)))
            }
        }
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
    fun `each request about a reset goes to its own address`() = runTest {
        val seen = mutableListOf<String>()
        val attempt = LiveAttempt("k", "pool", "Resets", LiveAttemptState.Used, at = 5)
        val connection = connection { request ->
            seen += "${request.method.value} ${request.url.encodedPath}"
            respond(HubJson.encodeToString(attempt))
        }
        val requests =
            listOf(
                HubResetRequest.Use("a", "k", UseReset("pool", "ticket")),
                HubResetRequest.Settle("a", "k", LiveAttemptAction.CHECK),
                HubResetRequest.Settle("a", "k", LiveAttemptAction.RETRY),
                HubResetRequest.Settle("a", "k", LiveAttemptAction.CLOSE),
            )
        val answers = connection.use { open -> requests.map { open.reset("token", it) } }
        assertEquals(List(4) { HubAnswer.Ok(HubResetAnswer.Attempt(attempt)) }, answers)
        val path = "/v1/accounts/a/resets/attempts/k"
        assertEquals(
            listOf("PUT $path", "POST $path/check", "POST $path/retry", "POST $path/close"),
            seen,
        )
    }

    @Test
    fun `the hub asks for another reset`() = runTest {
        val seen = mutableListOf<String>()
        val connection = connection { request ->
            seen += "${request.method.value} ${request.url.encodedPath}"
            respond("""{"answer":"notYet","retryAt":5}""")
        }
        val answer = connection.use { it.reset("token", HubResetRequest.Ask("a", "k")) }
        val ask = LiveAsk(LiveAskAnswer.NotYet, retryAt = 5)
        assertEquals(HubAnswer.Ok(HubResetAnswer.Asked(ask)), answer)
        assertEquals(listOf("PUT /v1/accounts/a/resets/asks/k"), seen)
    }

    @Test
    fun `only an answer of the hub says that it used no reset`() = runTest {
        suspend fun answer(status: HttpStatusCode, text: String = "") = connection {
            respond(text, status)
        }
            .use { it.reset("token", HubResetRequest.Settle("a", "k", "check")) }
        fun refused(reason: ResetRefusalReason) = HubAnswer.Ok(HubResetAnswer.Refused(reason))
        assertEquals(
            refused(ResetRefusalReason.OldTicket),
            answer(HttpStatusCode.Conflict, """{"reason":"oldTicket"}"""),
        )
        assertEquals(refused(ResetRefusalReason.Unknown), answer(HttpStatusCode.NotFound))
        assertEquals(HubAnswer.UnknownDevice, answer(HttpStatusCode.Unauthorized))
        assertEquals(HubAnswer.NotAHub, answer(HttpStatusCode.InternalServerError))
        assertFalse(answer(HttpStatusCode.OK, "no attempt") is HubAnswer.Ok)
    }

    @Test
    fun `the hub hears which notice the app knows`() = runTest {
        var asked = ""
        val connection = connection { request ->
            asked = request.url.encodedPathAndQuery
            respond(HubJson.encodeToString(LiveNotices(emptyList(), isIncomplete = true)))
        }
        val answer = connection.use { it.notices("token", after = 7) }
        assertEquals("/v1/notices?after=7", asked)
        assertEquals(HubAnswer.Ok(LiveNotices(emptyList(), isIncomplete = true)), answer)
    }

    @Test
    fun `looking at an update and starting one use the same address`() = runTest {
        val seen = mutableListOf<String>()
        val update = HubUpdate(HubUpdateState.Downloading, "1.9.0")
        val connection = connection { request ->
            seen += "${request.method.value} ${request.url.encodedPath}"
            val status =
                if (request.method == HttpMethod.Post) HttpStatusCode.Accepted
                else HttpStatusCode.OK
            respond(HubJson.encodeToString(update), status)
        }
        connection.use {
            assertEquals(HubAnswer.Ok(update), it.update("token", start = false))
            assertEquals(HubAnswer.Ok(update), it.update("token", start = true))
        }
        assertEquals(listOf("GET /update", "POST /update"), seen)
    }

    @Test
    fun `a hub says when an update runs already or cannot run`() = runTest {
        val update = HubUpdate(HubUpdateState.Waiting, "1.9.0")
        val running = connection {
            respond(HubJson.encodeToString(update), HttpStatusCode.Conflict)
        }
        assertEquals(HubAnswer.Ok(update), running.use { it.update("token", start = true) })
        val unable = connection { respond("", HttpStatusCode.Forbidden) }
        assertEquals(HubAnswer.Ok(null), unable.use { it.update("token", start = true) })
    }

    private fun connection(
        answer: suspend MockRequestHandleScope.(HttpRequestData) -> HttpResponseData,
    ) =
        NetworkHubConnection(HubAddress("hub.local", 8750)) { _, configure ->
            HttpClient(MockEngine { answer(it) }) { configure() }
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
