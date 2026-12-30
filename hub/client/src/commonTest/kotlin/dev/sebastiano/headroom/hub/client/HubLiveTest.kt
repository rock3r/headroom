package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.PairingLink
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class HubLiveTest {
    private val hub = FakeHub()
    private val memory = FakeMemory()
    private val keeper = FakeKeeper()

    @Test
    fun `without a hub there is nothing to see and nobody is asked`() = runTest {
        val app = App(this)
        runCurrent()
        assertNull(app.live.view.value)
        assertFalse(app.live.send(HubRequest.Refresh(null)))
        assertEquals(emptyList(), hub.calls)
    }

    @Test
    fun `the states come after pairing and an older one is ignored`() = runTest {
        val app = App(this).paired()
        assertEquals(HubView(null, isLive = false), app.live.view.value)
        app.receives(state(2))
        assertEquals(HubView(state(2), isLive = true), app.live.view.value)
        app.receives(state(1))
        assertEquals(state(2), app.live.view.value?.state)
        app.receives(state(3))
        assertEquals(state(3), app.live.view.value?.state)
    }

    @Test
    fun `the last state is there at the next start before the hub answers`() = runTest {
        App(this).paired().receives(state(5))
        hub.hellos = emptyMap()
        val restarted = App(this)
        assertEquals(HubView(state(5), isLive = false), restarted.live.view.value)
        runCurrent()
        assertEquals(HubHealth.Unreachable, restarted.health)
        assertEquals(HubView(state(5), isLive = false), restarted.live.view.value)
    }

    @Test
    fun `the state of another hub and a broken one are not shown`() = runTest {
        App(this).paired().receives(state(5))
        val good = assertNotNull(keeper.text)
        for (bad in listOf(good.replace("hub-1", "hub-2"), "{", "[]")) {
            keeper.text = bad
            assertEquals(HubView(null, isLive = false), App(this).live.view.value)
        }
    }

    @Test
    fun `a short break is not shown and a longer one is`() = runTest {
        val app = App(this).paired().receives(state(1))
        hub.states.emit(HubAnswer.Unreachable)
        hub.hellos = emptyMap()
        runCurrent()
        assertEquals(HubView(state(1), isLive = true), app.live.view.value)
        assertEquals(HubHealth.Fine, app.health)

        pass(2)
        assertEquals(HubView(state(1), isLive = false), app.live.view.value)
        assertEquals(HubHealth.Unreachable, app.health)

        hub.hellos = mapOf(FAR to HubAnswer.Ok(hub.hello))
        hub.states.emit(HubAnswer.Ok(state(2)))
        pass(61)
        assertEquals(HubView(state(2), isLive = true), app.live.view.value)
        assertEquals(HubHealth.Fine, app.health)
        assertEquals(FAR, (app.controller.state.value as HubState.Connected).address)
    }

    @Test
    fun `a hub that is away is asked less and less often`() = runTest {
        val app = App(this).paired().receives(state(1))
        hub.states.emit(HubAnswer.Unreachable)
        hub.hellos = emptyMap()
        hub.calls.clear()
        advanceTimeBy(10.minutes)
        // Each search asks both addresses.
        assertTrue(hub.calls.size in 20..36, "${hub.calls.size}")

        hub.hellos = mapOf(NEAR to HubAnswer.Ok(hub.hello))
        hub.states.emit(HubAnswer.Ok(state(2)))
        app.live.wake()
        runCurrent()
        assertEquals(HubView(state(2), isLive = true), app.live.view.value)
    }

    @Test
    fun `a device that the hub removed stops asking`() = runTest {
        val app = App(this).paired().receives(state(1))
        hub.knowsDevice = false
        hub.states.emit(HubAnswer.Unreachable)
        pass(5)
        assertEquals(HubHealth.Removed, app.health)
        assertEquals(HubView(state(1), isLive = false), app.live.view.value)
        hub.calls.clear()
        advanceTimeBy(60.minutes)
        assertEquals(emptyList(), hub.calls)
    }

    @Test
    fun `a new hub in the place of an old one starts with nothing`() = runTest {
        val app = App(this).paired().receives(state(5))
        hub.knowsDevice = false
        hub.states.emit(HubAnswer.Unreachable)
        pass(5)
        assertEquals(HubHealth.Removed, app.health)

        hub.knowsDevice = true
        hub.hello = hub.hello.copy(hubId = "hub-2")
        hub.hellos = mapOf(NEAR to HubAnswer.Ok(hub.hello))
        app.paired(link.copy(hubId = "hub-2"))
        assertEquals(HubView(null, isLive = false), app.live.view.value)
        assertNull(keeper.text)

        app.receives(state(1))
        pass(5)
        assertEquals(HubView(state(1), isLive = true), app.live.view.value)
    }

    @Test
    fun `leaving forgets the state here too`() = runTest {
        val app = App(this).paired().receives(state(1))
        assertNotNull(keeper.text)
        app.controller.leave()
        runCurrent()
        assertNull(app.live.view.value)
        assertNull(keeper.text)
    }

    @Test
    fun `requests and the history go to the hub`() = runTest {
        val app = App(this).paired()
        val rename = HubRequest.Rename("a", "Work")
        assertTrue(app.live.send(rename))
        assertEquals(listOf<HubRequest>(rename), hub.requests)
        assertEquals(10.0, app.live.history("a", "weekly")?.points?.single()?.usedPercent)
        hub.hellos = emptyMap()
        assertFalse(app.live.send(rename))
        assertNull(app.live.history("a", "weekly"))
    }

    @Test
    fun `a hub that answers a request is followed again at once`() = runTest {
        val app = App(this).paired().receives(state(1))
        hub.states.emit(HubAnswer.Unreachable)
        hub.hellos = emptyMap()
        advanceTimeBy(10.minutes)

        hub.hellos = mapOf(NEAR to HubAnswer.Ok(hub.hello))
        hub.states.emit(HubAnswer.Ok(state(2)))
        assertTrue(app.live.send(HubRequest.Refresh(null)))
        runCurrent()
        assertEquals(HubView(state(2), isLive = true), app.live.view.value)
    }

    @Test
    fun `nobody is asked while the app rests and it follows at once after that`() = runTest {
        val follows = MutableStateFlow(true)
        val app = App(this, follows).paired().receives(state(1))
        follows.value = false
        runCurrent()
        assertEquals(HubView(state(1), isLive = false), app.live.view.value)
        // The hub did nothing wrong.
        assertEquals(HubHealth.Fine, app.health)
        hub.calls.clear()
        hub.states.emit(HubAnswer.Ok(state(2)))
        advanceTimeBy(60.minutes)
        assertEquals(emptyList(), hub.calls)
        assertEquals(state(1), app.live.view.value?.state)

        follows.value = true
        runCurrent()
        assertEquals(HubView(state(2), isLive = true), app.live.view.value)
    }

    @Test
    fun `an app that rests can catch up once`() = runTest {
        val app = App(this, MutableStateFlow(false)).paired()
        hub.states.emit(HubAnswer.Ok(state(3)))
        hub.calls.clear()
        assertTrue(app.live.catchUp())
        assertEquals(HubView(state(3), isLive = false), app.live.view.value)
        assertEquals(1, hub.calls.count { it == "live" })
        assertNotNull(keeper.text)

        hub.states.emit(HubAnswer.Ok(state(4)))
        advanceTimeBy(60.minutes)
        assertEquals(state(3), app.live.view.value?.state)
    }

    @Test
    fun `catching up says when it did not work`() = runTest {
        assertFalse(App(this).live.catchUp())

        val app = App(this, MutableStateFlow(false)).paired()
        // The hub is there, but it says nothing.
        assertFalse(app.live.catchUp())
        hub.hellos = emptyMap()
        assertFalse(app.live.catchUp())
        hub.hellos = mapOf(NEAR to HubAnswer.Ok(hub.hello))
        hub.knowsDevice = false
        assertFalse(app.live.catchUp())
        assertEquals(HubHealth.Removed, app.health)
    }

    @Test
    fun `an answer that comes after leaving does not bring the hub back`() = runTest {
        val app = App(this, MutableStateFlow(false)).paired()
        val caughtUp = backgroundScope.async { app.live.catchUp() }
        runCurrent()
        app.controller.leave()
        runCurrent()
        assertNull(app.live.view.value)

        hub.states.emit(HubAnswer.Ok(state(3)))
        runCurrent()
        assertNull(app.live.view.value)
        assertNull(keeper.text)
        assertFalse(caughtUp.await())
    }

    @Test
    fun `a late answer changes nothing for an app that follows the hub by then`() = runTest {
        for (answer in listOf(HubAnswer.Ok(state(1)), HubAnswer.Unreachable)) {
            val follows = MutableStateFlow(false)
            val app = App(this, follows).paired()
            val late = CompletableDeferred<HubAnswer<LiveState>>()
            hub.lateState = late
            val caughtUp = backgroundScope.async { app.live.catchUp() }
            runCurrent()
            follows.value = true
            app.receives(state(2))

            late.complete(answer)
            runCurrent()
            assertEquals(HubView(state(2), isLive = true), app.live.view.value)
            assertEquals(HubHealth.Fine, app.health)
            assertTrue(caughtUp.await())
        }
    }

    @Test
    fun `an app that follows the hub has nothing to catch up on`() = runTest {
        val app = App(this).paired().receives(state(1))
        hub.calls.clear()
        assertTrue(app.live.catchUp())
        assertEquals(emptyList(), hub.calls)
    }

    private inner class App(
        private val scope: TestScope,
        follows: StateFlow<Boolean> = MutableStateFlow(true),
    ) {
        val controller = HubController(hub, memory, scope.backgroundScope, StoppedClock)
        val live = HubLive(hub, controller, keeper, scope.backgroundScope, follows)
        val health
            get() = (controller.state.value as HubState.Connected).health

        fun paired(with: PairingLink = link): App {
            controller.open(with.text)
            controller.confirm("Studio")
            scope.pass(1)
            controller.enter(NUMBER)
            scope.runCurrent()
            return this
        }

        suspend fun receives(state: LiveState): App {
            hub.states.emit(HubAnswer.Ok(state))
            scope.runCurrent()
            return this
        }
    }

    private fun TestScope.pass(seconds: Int) {
        advanceTimeBy(seconds.seconds)
        runCurrent()
    }

    private fun state(number: Long) =
        LiveState(number, emptyList(), LiveSettings(15, keepLongHistory = true))
}

private class FakeKeeper : HubStateKeeper {
    var text: String? = null

    override fun load(): String? = text

    override fun save(text: String) {
        this.text = text
    }

    override fun clear() {
        text = null
    }
}
