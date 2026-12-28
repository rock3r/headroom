package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.MoveAnswer
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MoveState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlinx.coroutines.test.runTest

class HubMoveCallsTest {
    private val seen = mutableListOf<String>()

    @Test
    fun `each step of a move has its own call`() = runTest {
        val steps =
            listOf(
                HubMoveRequest.Prepare("m", MoveRequest(emptyList())),
                HubMoveRequest.Look("m"),
                HubMoveRequest.Commit("m"),
                HubMoveRequest.Abort("m"),
            )
        val answer = MoveAnswer(MoveState.Prepared)
        steps.forEach {
            val got = ask(HttpStatusCode.OK, HubJson.encodeToString(answer), it)
            assertEquals(HubAnswer.Ok(HubMoveAnswer.Is(answer)), got)
        }
        val path = "/v1/moves/m"
        assertEquals(
            listOf("PUT $path", "GET $path", "POST $path/commit", "POST $path/abort"),
            seen,
        )
    }

    @Test
    fun `a refusal and a move that is not there are clear answers`() = runTest {
        val refusal = MoveRefusal(MoveProblem.Busy, "a")
        assertEquals(
            HubAnswer.Ok(HubMoveAnswer.Refused(refusal)),
            ask(HttpStatusCode.Conflict, HubJson.encodeToString(refusal)),
        )
        assertEquals(HubAnswer.Ok(HubMoveAnswer.NotThere), ask(HttpStatusCode.NotFound))
        assertEquals(HubAnswer.UnknownDevice, ask(HttpStatusCode.Unauthorized))
    }

    @Test
    fun `nothing else says where a move is`() = runTest {
        listOf(
                HttpStatusCode.BadRequest,
                HttpStatusCode.Forbidden,
                HttpStatusCode.InternalServerError,
                HttpStatusCode.OK,
            )
            .forEach { assertFalse(ask(it, "no answer") is HubAnswer.Ok, "$it") }
    }

    private suspend fun ask(
        status: HttpStatusCode,
        text: String = "",
        request: HubMoveRequest = HubMoveRequest.Commit("m"),
    ): HubAnswer<HubMoveAnswer> {
        val engine = MockEngine {
            seen += "${it.method.value} ${it.url.encodedPath}"
            respond(text, status)
        }
        val connection =
            NetworkHubConnection(HubAddress("192.168.1.5", 8750)) { _, configure ->
                HttpClient(engine, configure)
            }
        return connection.use { it.move("token", request) }
    }
}
