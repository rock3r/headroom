package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubMemory
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.NetworkHubConnector
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.jupiter.api.io.TempDir

/** The app's own code against a real hub, over HTTPS. */
class RealPairingTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `an app pairs, checks the hub and leaves`() =
        withHub(temp) { hub ->
            val owner = Owner(hub, HubClient(hub.port).setUp(hub))
            runBlocking {
                val memory = TextMemory()
                val app = HubController(NetworkHubConnector(), memory, this)
                app.open(owner.newLink().text)
                app.confirm("Studio")
                app.awaitState<HubState.EnterNumber>()

                val waiting = owner.get("/add-device").headers().firstValue("Location").get()
                val page = owner.get(waiting).body().withoutTags()
                app.enter(Regex("""\b\d{3}\s?\d{3}\b""").find(page)!!.value)
                owner.post("/approve-device", "id" to waiting.substringAfter('='))
                val connected = app.awaitState<HubState.Connected>()
                assertEquals(HubHealth.Fine, connected.health)
                assertEquals("127.0.0.1:${hub.port}", connected.address)

                app.leave()
                assertEquals(HubState.NotConnected(), app.awaitState<HubState.NotConnected>())
                assertNull(memory.load())
                assertEquals(false, "Studio" in owner.get("/").body())
            }
        }

    @Test
    fun `an app does not talk to a hub with another certificate`() =
        withHub(temp) { hub ->
            val link = Owner(hub, HubClient(hub.port).setUp(hub)).newLink()
            runBlocking {
                NetworkHubConnector().connect(link.addresses.first(), "a1".repeat(32)).use {
                    assertEquals(HubAnswer.OtherCertificate, it.hello())
                }
                NetworkHubConnector().connect(link.addresses.first(), link.fingerprint).use {
                    assertIs<HubAnswer.Ok<*>>(it.hello())
                    assertEquals(HubAnswer.UnknownDevice, it.device("wrong"))
                }
            }
        }

    private suspend inline fun <reified T : HubState> HubController.awaitState(): T =
        withTimeout(20.seconds) { state.first { it is T } as T }
}

private class TextMemory : HubMemory {
    private var text: String? = null

    override fun load(): String? = text

    override fun save(text: String): Boolean {
        this.text = text
        return true
    }

    override fun clear(): Boolean {
        text = null
        return true
    }
}
