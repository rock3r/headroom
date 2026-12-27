package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.HttpStatusCode
import kotlin.test.Test
import kotlin.test.assertEquals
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

    private fun state(number: Long) =
        LiveState(number, emptyList(), LiveSettings(15, keepLongHistory = true))
}
