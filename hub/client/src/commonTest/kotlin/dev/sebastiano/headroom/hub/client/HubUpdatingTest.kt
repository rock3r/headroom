package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import dev.sebastiano.headroom.hub.protocol.ProtocolVersion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class HubUpdatingTest {
    private val ready = HubUpdate(HubUpdateState.Idle, "1.9.0")
    private val hub = FakeHub().also { it.update = ready }
    private val downloading = HubUpdate(HubUpdateState.Downloading, "1.9.0")

    @Test
    fun `the app asks by itself which version is ready`() = runTest {
        hub.update = HubUpdate(HubUpdateState.Idle)
        val (controller, _) = connected()
        assertEquals(hub.update, controller.shown.update)
        hub.update = ready
        pass(5 * 3_600)
        assertNull(controller.shown.update?.targetVersion)
        pass(2 * 3_600)
        assertEquals(ready, controller.shown.update)
    }

    @Test
    fun `a hub that cannot update itself is not asked`() = runTest {
        val (controller, updating) = connected(canUpdate = false)
        look(controller)
        assertNull(controller.shown.update)
        updating.start()
        pass(1)
        assertFalse("update" in hub.calls)
    }

    @Test
    fun `the user starts an update and sees it through`() = runTest {
        val (controller, updating) = connected()
        look(controller)
        updating.start()
        assertEquals(downloading, controller.shown.update)
        runCurrent()
        assertEquals(1, hub.updatesStarted)

        hub.update = HubUpdate(HubUpdateState.Restarting, "1.9.0")
        pass(4)
        assertEquals(hub.update, controller.shown.update)

        // While the hub restarts, its silence is no trouble.
        hub.hellos = emptyMap()
        pass(60)
        assertEquals(HubUpdateState.Restarting, controller.shown.update?.state)

        hub.update = HubUpdate(HubUpdateState.Idle)
        hub.say(version = "1.9.0")
        pass(10)
        assertEquals("1.9.0", controller.shown.version)
        assertEquals(HubHealth.Fine, controller.shown.health)
        assertEquals(hub.update, controller.shown.update)
    }

    @Test
    fun `an update that somebody else started is followed too`() = runTest {
        val (controller, _) = connected()
        hub.update = downloading
        look(controller)
        hub.update = HubUpdate(HubUpdateState.Failed, "1.9.0", "The disk is full.")
        pass(4)
        assertEquals(hub.update, controller.shown.update)
        // After that, only the user or the screen asks.
        val calls = hub.calls.size
        pass(120)
        assertEquals(calls, hub.calls.size)
    }

    @Test
    fun `a hub that does not come back is in trouble`() = runTest {
        val (controller, _) = connected()
        hub.update = downloading
        look(controller)
        hub.hellos = emptyMap()
        pass(9 * 60)
        assertEquals(downloading, controller.shown.update)
        pass(2 * 60)
        assertNull(controller.shown.update)
        assertEquals(HubHealth.Unreachable, controller.shown.health)
    }

    @Test
    fun `a long download is no silence`() = runTest {
        val (controller, _) = connected()
        hub.update = downloading
        look(controller)
        pass(30 * 60)
        assertEquals(downloading, controller.shown.update)
    }

    @Test
    fun `a hub that is too old for this app can still be updated`() = runTest {
        val (controller, updating) = connected()
        hub.say(version = "0.9.0", protocol = ProtocolVersion(0, 1))
        look(controller)
        assertEquals(HubHealth.HubTooOld, controller.shown.health)
        assertEquals(ready, controller.shown.update)
        updating.start()
        runCurrent()
        assertEquals(1, hub.updatesStarted)
        assertEquals(downloading, controller.shown.update)
    }

    @Test
    fun `an update that did not begin says so`() = runTest {
        val (controller, updating) = connected()
        look(controller)
        hub.isAway = true
        updating.start()
        runCurrent()
        assertEquals(ready, controller.shown.update)
        assertEquals(HubNotice.UpdateDidNotBegin, controller.shown.notice)
        hub.isAway = false
        updating.start()
        runCurrent()
        assertEquals(downloading, controller.shown.update)
        assertNull(controller.shown.notice)
    }

    @Test
    fun `a check does not stop an update that is about to start`() = runTest {
        val (controller, updating) = connected()
        updating.start()
        controller.check()
        controller.check(quietly = true)
        pass(1)
        assertEquals(1, hub.updatesStarted)
        assertEquals(downloading, controller.shown.update)
        assertFalse(controller.shown.isChecking)
        // Later checks work again.
        hub.update = ready
        controller.check()
        pass(1)
        assertEquals(ready, controller.shown.update)
    }

    @Test
    fun `a second click starts nothing`() = runTest {
        val (controller, updating) = connected()
        look(controller)
        updating.start()
        updating.start()
        runCurrent()
        updating.start()
        runCurrent()
        assertEquals(1, hub.updatesStarted)
    }

    private fun FakeHub.say(
        version: String = "1.8.0",
        canUpdate: Boolean = true,
        protocol: ProtocolVersion = hello.protocol,
    ) {
        val new = hello.copy(hubVersion = version, canUpdate = canUpdate, protocol = protocol)
        hellos = mapOf(NEAR to HubAnswer.Ok(new))
    }

    private val HubController.shown: HubState.Connected
        get() = state.value as HubState.Connected

    private fun TestScope.connected(
        canUpdate: Boolean = true,
    ): Pair<HubController, HubUpdating> {
        val controller = HubController(hub, FakeMemory(), backgroundScope, StoppedClock)
        val updating = HubUpdating(hub, controller, backgroundScope)
        hub.say(canUpdate = canUpdate)
        controller.open(link.text)
        controller.confirm("Studio")
        pass(1)
        controller.enter(NUMBER)
        runCurrent()
        return controller to updating
    }

    private fun TestScope.look(controller: HubController) {
        controller.check(quietly = true)
        runCurrent()
    }

    private fun TestScope.pass(seconds: Int) {
        advanceTimeBy(seconds.seconds)
        runCurrent()
    }
}
