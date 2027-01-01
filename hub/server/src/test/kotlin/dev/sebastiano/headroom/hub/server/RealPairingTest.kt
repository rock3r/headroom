package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubMemory
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.HubStateKeeper
import dev.sebastiano.headroom.hub.client.HubUpdating
import dev.sebastiano.headroom.hub.client.NetworkHubConnector
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import dev.sebastiano.headroom.hub.protocol.LiveError
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import dev.sebastiano.headroom.model.QuotaErrorKind
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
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

                val number = owner.number()
                app.enter(number.reversed().takeIf { it != number } ?: "x")
                withTimeout(20.seconds) {
                    app.state.first { (it as? HubState.EnterNumber)?.problem != null }
                }
                app.enter(number)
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
    fun `an app follows the accounts of a hub and changes them`() {
        val providers = FakeProviders()
        withHub(temp, providers = providers.access) { hub ->
            val owner = Owner(hub, HubClient(hub.port).setUp(hub))
            runBlocking {
                val work = Job()
                val keeper = TextKeeper()
                val scope = CoroutineScope(coroutineContext + work)
                val app = HubController(NetworkHubConnector(), TextMemory(), scope)
                val live = HubLive(NetworkHubConnector(), app, keeper, scope)
                app.open(owner.newLink().text)
                app.confirm("Studio")
                app.awaitState<HubState.EnterNumber>()
                app.enter(owner.number())
                assertEquals(emptyList(), live.next { true }.accounts)

                owner.addKey(API_KEY)
                val id =
                    live.next { it.accounts.singleOrNull()?.quota != null }.accounts.single().id
                assertTrue(live.send(HubRequest.Rename(id, "Work")))
                live.next { it.accounts.single().nickname == "Work" }
                assertFalse(live.send(HubRequest.Rename("nobody", "Work")))
                assertTrue(live.send(HubRequest.Sort(listOf(id))))
                assertTrue(live.send(HubRequest.Settings(SettingsChange(syncMinutes = 60))))
                live.next { it.settings.syncMinutes == 60 }
                assertEquals(40.0, live.history(id, "five_hour")?.points?.first()?.usedPercent)

                providers.quotaError = QuotaErrorKind.Network
                assertTrue(live.send(HubRequest.Refresh(null)))
                live.next { it.accounts.single().error == LiveError.Network }
                assertTrue(live.send(HubRequest.Remove(id)))
                live.next { it.accounts.isEmpty() }
                assertFalse(API_KEY in keeper.text.orEmpty())

                val path = Regex("""/remove-device\?id=[^"]+""").find(owner.get("/").body())!!.value
                owner.post("/remove-device", "id" to path.substringAfter('='))
                withTimeout(20.seconds) {
                    app.state.first { (it as? HubState.Connected)?.health == HubHealth.Removed }
                }
                assertEquals(false, live.view.value?.isLive)
                work.cancel()
            }
        }
    }

    @Test
    fun `an app starts an update of the hub and hears that it failed`() =
        withHub(temp, updater = Updater(FakeReleases(readHubVersion().build + 1)) {}) { hub ->
            val owner = Owner(hub, HubClient(hub.port).setUp(hub))
            runBlocking {
                hub.updates.look()
                val work = Job()
                val scope = CoroutineScope(coroutineContext + work)
                val app = HubController(NetworkHubConnector(), TextMemory(), scope)
                val updating = HubUpdating(NetworkHubConnector(), app, scope)
                suspend fun await(state: HubUpdateState) =
                    withTimeout(20.seconds) {
                        app.state.first { (it as? HubState.Connected)?.update?.state == state }
                    }
                        as HubState.Connected
                app.open(owner.newLink().text)
                app.confirm("Studio")
                app.awaitState<HubState.EnterNumber>()
                app.enter(owner.number())
                assertEquals("1.8.0", await(HubUpdateState.Idle).update?.targetVersion)

                updating.start()
                await(HubUpdateState.Waiting)
                hub.updates.refused("Not this one.")
                val failed = await(HubUpdateState.Failed)
                assertContains(failed.update?.message.orEmpty(), "Not this one.")
                assertNull(failed.notice)
                work.cancel()
            }
        }

    private suspend fun HubLive.next(fits: (LiveState) -> Boolean): LiveState =
        withTimeout(20.seconds) {
            view.first { it?.isLive == true && it.state?.let(fits) == true }!!.state!!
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

private class TextKeeper : HubStateKeeper {
    @Volatile var text: String? = null

    override fun load(): String? = text

    override fun save(text: String) {
        this.text = text
    }

    override fun clear() {
        text = null
    }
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
