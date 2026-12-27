package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.ProtocolVersion
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class HubControllerTest {
    private val hub = FakeHub()
    private val memory = FakeMemory()

    @Test
    fun `a link leads to a connected hub in three steps`() = runTest {
        val controller = controller()
        assertEquals(HubState.NotConnected(), controller.state.value)

        controller.open(link.text)
        assertEquals(HubState.Confirm(listOf(NEAR, FAR)), controller.state.value)
        runCurrent()
        assertEquals(emptyList(), hub.calls)

        controller.confirm("Studio")
        settle()
        assertEquals(enterNumber(), controller.state.value)

        controller.enter(NUMBER)
        assertEquals(enterNumber().copy(isChecking = true), controller.state.value)
        assertNull(memory.text)
        runCurrent()
        assertEquals(connected(), controller.state.value)
        assertEquals(connected(HubHealth.Unknown), controller().state.value)
    }

    @Test
    fun `the third wrong number ends the pairing`() = runTest {
        val controller = controller()
        controller.startPairing(this)
        controller.type(WRONG_NUMBER, this)
        assertEquals(enterNumber(NumberProblem.Wrong), controller.state.value)
        controller.type(WRONG_NUMBER, this)
        assertEquals(enterNumber(NumberProblem.WrongWithOneTryLeft), controller.state.value)
        controller.type(WRONG_NUMBER, this)
        assertEquals(HubState.Failed(NEAR, HubFailure.WrongNumber), controller.state.value)
        assertNull(memory.text)
    }

    @Test
    fun `the right number works after a wrong one`() = runTest {
        val controller = controller()
        controller.startPairing(this)
        controller.type(WRONG_NUMBER, this)
        controller.type(NUMBER, this)
        assertEquals(connected(), controller.state.value)
    }

    @Test
    fun `a number is sent once also when the user is quick`() = runTest {
        val controller = controller()
        controller.startPairing(this)
        controller.enter(WRONG_NUMBER)
        controller.enter(WRONG_NUMBER)
        runCurrent()
        assertEquals(enterNumber(NumberProblem.Wrong), controller.state.value)
        assertEquals(1, hub.calls.count { it == "confirm" })
    }

    @Test
    fun `a number can be typed with a space`() = runTest {
        val controller = controller()
        controller.startPairing(this)
        controller.type(NUMBER.chunked(3).joinToString(" "), this)
        assertEquals(connected(), controller.state.value)
    }

    @Test
    fun `the right number counts also when its answer is lost`() = runTest {
        val controller = controller()
        controller.startPairing(this)
        hub.losesAnswers = true
        controller.type(NUMBER, this)
        assertEquals(enterNumber(NumberProblem.NoAnswer), controller.state.value)
        assertNull(memory.text)
        hub.losesAnswers = false
        pass()
        assertEquals(connected(), controller.state.value)
    }

    @Test
    fun `the app uses the name that the hub gives it`() = runTest {
        hub.deviceName = "Studio 2"
        val controller = controller()
        controller.startPairing(this)
        assertEquals(HubState.EnterNumber(NEAR, "Studio 2", END), controller.state.value)
    }

    @Test
    fun `cancelling tells the hub that nobody waits`() = runTest {
        val controller = controller()
        controller.startPairing(this)
        controller.cancel()
        runCurrent()
        assertEquals(HubState.NotConnected(), controller.state.value)
        assertEquals(TOKEN, hub.leftWith)
        pass()
        assertEquals(HubState.NotConnected(), controller.state.value)
        assertNull(memory.text)
    }

    @Test
    fun `no code goes to something that is not the right hub`() = runTest {
        val hello = hub.hello
        val cases =
            mapOf(
                HubAnswer.Unreachable to HubFailure.Unreachable,
                HubAnswer.OtherCertificate to HubFailure.OtherCertificate,
                HubAnswer.NotAHub to HubFailure.OtherHub,
                HubAnswer.Ok(hello.copy(hubId = "other")) to HubFailure.OtherHub,
                HubAnswer.Ok(hello.copy(protocol = ProtocolVersion(0, 1))) to HubFailure.HubTooOld,
                HubAnswer.Ok(hello.copy(protocol = ProtocolVersion(99, 0))) to HubFailure.AppTooOld,
            )
        for ((answer, reason) in cases) {
            hub.hellos = mapOf(NEAR to answer, FAR to HubAnswer.Unreachable)
            val controller = controller()
            controller.startPairing(this)
            val version = "1.8.0".takeIf { reason == HubFailure.HubTooOld }
            assertEquals(HubState.Failed(NEAR, reason, version), controller.state.value)
        }
        assertTrue(hub.calls.all { it == "hello" })
    }

    @Test
    fun `the same link works again after the hub was away`() = runTest {
        hub.hellos = emptyMap()
        val controller = controller()
        controller.startPairing(this)
        assertIs<HubState.Failed>(controller.state.value)
        hub.hellos = mapOf(FAR to HubAnswer.Ok(hub.hello))
        controller.tryAgain()
        settle()
        assertEquals(HubState.EnterNumber(FAR, "Studio", END), controller.state.value)
    }

    @Test
    fun `a slow address does not hold up a good one`() = runTest {
        hub.silent = NEAR
        val controller = controller()
        controller.startPairing(this)
        assertEquals(HubState.EnterNumber(FAR, "Studio", END), controller.state.value)
    }

    @Test
    fun `the hub says why it does not take the code`() = runTest {
        val cases =
            mapOf(
                PairRefusal.UnknownCode to HubFailure.LinkUnknown,
                PairRefusal.ExpiredCode to HubFailure.LinkExpired,
                PairRefusal.UsedCode to HubFailure.LinkUsed,
            )
        for ((refusal, reason) in cases) {
            hub.refusal = refusal
            val controller = controller()
            controller.startPairing(this)
            assertEquals(HubState.Failed(NEAR, reason), controller.state.value)
            controller.tryAgain()
            assertEquals(HubState.NotConnected(), controller.state.value)
        }
    }

    @Test
    fun `the user can refuse the device or forget the number`() = runTest {
        val refused = controller()
        refused.startPairing(this)
        hub.knowsDevice = false
        pass()
        assertEquals(HubState.Failed(NEAR, HubFailure.Refused), refused.state.value)

        hub.knowsDevice = true
        val forgotten = controller()
        forgotten.startPairing(this)
        pass(11)
        assertEquals(HubState.Failed(NEAR, HubFailure.TooLate), forgotten.state.value)
        assertEquals(TOKEN, hub.leftWith)
    }

    @Test
    fun `a hub that is away for a moment does not end the pairing`() = runTest {
        val controller = controller()
        controller.startPairing(this)
        hub.isAway = true
        pass()
        assertEquals(enterNumber(), controller.state.value)
        controller.type(NUMBER, this)
        assertEquals(enterNumber(NumberProblem.NoAnswer), controller.state.value)
        hub.isAway = false
        controller.type(NUMBER, this)
        assertEquals(connected(), controller.state.value)
    }

    @Test
    fun `a token that cannot be stored is given back`() = runTest {
        memory.isBroken = true
        val controller = controller()
        controller.startPairing(this)
        controller.type(NUMBER, this)
        assertEquals(HubState.Failed(NEAR, HubFailure.CouldNotSave), controller.state.value)
        runCurrent()
        assertEquals(TOKEN, hub.leftWith)
    }

    @Test
    fun `a text that is no link says so and leaves the rest alone`() = runTest {
        val controller = controller()
        controller.open("https://example.com")
        assertEquals(HubState.NotConnected(HubNotice.NotALink), controller.state.value)

        controller.startPairing(this)
        val waiting = controller.state.value
        controller.open("https://example.com")
        assertEquals(waiting, controller.state.value)
    }

    @Test
    fun `another link does not replace a hub that works`() = runTest {
        val controller = connectedController(this)
        controller.open(link.text)
        assertEquals(
            connected().copy(notice = HubNotice.AlreadyConnected),
            controller.state.value,
        )
    }

    @Test
    fun `a check says what is wrong with the hub`() = runTest {
        val controller = connectedController(this)
        val hello = hub.hello
        val cases =
            mapOf(
                HubAnswer.Unreachable to HubHealth.Unreachable,
                HubAnswer.OtherCertificate to HubHealth.OtherCertificate,
                HubAnswer.Ok(hello.copy(hubId = "other")) to HubHealth.OtherHub,
                HubAnswer.Ok(hello.copy(protocol = ProtocolVersion(0, 1))) to HubHealth.HubTooOld,
                HubAnswer.Ok(hello.copy(protocol = ProtocolVersion(99, 0))) to HubHealth.AppTooOld,
            )
        for ((answer, health) in cases) {
            hub.hellos = mapOf(NEAR to answer)
            controller.check()
            assertEquals(true, (controller.state.value as HubState.Connected).isChecking)
            settle()
            assertEquals(connected(health), controller.state.value)
        }
        hub.hellos = mapOf(NEAR to HubAnswer.Ok(hello))
        hub.knowsDevice = false
        controller.check()
        settle()
        assertEquals(connected(HubHealth.Removed), controller.state.value)
        assertNotNull(memory.text)
    }

    @Test
    fun `a quiet check shows only what has changed`() = runTest {
        val controller = connectedController(this)
        hub.knowsDevice = false
        controller.check(quietly = true)
        assertEquals(connected(), controller.state.value)
        runCurrent()
        assertEquals(connected(HubHealth.Removed), controller.state.value)
    }

    @Test
    fun `a check that the user asks for shows also during a quiet one`() = runTest {
        val controller = connectedController(this)
        controller.check(quietly = true)
        controller.check()
        assertEquals(connected().copy(isChecking = true), controller.state.value)
        settle()
        assertEquals(connected(), controller.state.value)
    }

    @Test
    fun `a check remembers a new version and the address that works`() = runTest {
        val controller = connectedController(this)
        hub.hellos = mapOf(FAR to HubAnswer.Ok(hub.hello.copy(hubVersion = "1.9.0")))
        controller.check()
        settle()
        val now = HubState.Connected(FAR, "1.9.0", HubHealth.Fine, NOW)
        assertEquals(now, controller.state.value)
        assertEquals(
            now.copy(health = HubHealth.Unknown, checkedAt = null),
            controller().state.value,
        )
    }

    @Test
    fun `a device that was removed can use a new link`() = runTest {
        val controller = connectedController(this)
        hub.knowsDevice = false
        controller.check()
        settle()
        controller.open(link.text)
        assertIs<HubState.Confirm>(controller.state.value)
        // The old connection stays until the new one is there.
        controller.cancel()
        assertEquals(connected(HubHealth.Removed), controller.state.value)
        assertNotNull(memory.text)
    }

    @Test
    fun `leaving works also when the hub does not answer`() = runTest {
        val first = connectedController(this)
        first.leave()
        assertEquals(HubState.Leaving, first.state.value)
        runCurrent()
        assertEquals(HubState.NotConnected(), first.state.value)
        assertEquals(TOKEN, hub.leftWith)
        assertNull(memory.text)

        val second = connectedController(this)
        hub.hellos = emptyMap()
        second.leave()
        runCurrent()
        assertEquals(
            HubState.NotConnected(HubNotice.RemoveInDashboard, NEAR),
            second.state.value,
        )
        assertNull(memory.text)
    }

    @Test
    fun `forgetting a hub that removed this device needs no answer`() = runTest {
        val controller = connectedController(this)
        hub.knowsDevice = false
        controller.check()
        settle()
        hub.hellos = emptyMap()
        controller.leave()
        runCurrent()
        assertEquals(HubState.NotConnected(), controller.state.value)
        assertNull(memory.text)
    }

    @Test
    fun `the search and a check stay long enough to see`() = runTest {
        val controller = controller()
        controller.open(link.text)
        controller.confirm("Studio")
        advanceTimeBy(300.milliseconds)
        assertEquals(HubState.Contacting(NEAR), controller.state.value)
        settle()
        controller.type(NUMBER, this)
        controller.check()
        advanceTimeBy(300.milliseconds)
        assertEquals(connected().copy(isChecking = true), controller.state.value)
        settle()
        assertEquals(connected(), controller.state.value)
    }

    @Test
    fun `cancelling a search that has its answer tells the hub`() = runTest {
        val controller = controller()
        controller.open(link.text)
        controller.confirm("Studio")
        advanceTimeBy(300.milliseconds)
        controller.cancel()
        runCurrent()
        assertEquals(TOKEN, hub.leftWith)
    }

    @Test
    fun `an old hub says which version it has`() = runTest {
        val controller = connectedController(this)
        val old = hub.hello.copy(hubVersion = "0.9.0", protocol = ProtocolVersion(0, 1))
        hub.hellos = mapOf(NEAR to HubAnswer.Ok(old))
        controller.check()
        settle()
        assertEquals(
            connected(HubHealth.HubTooOld).copy(version = "0.9.0"),
            controller.state.value,
        )
    }

    @Test
    fun `only a link that can still work is tried again`() {
        val again = HubFailure.entries.filter { it.canTryAgain }
        assertEquals(
            listOf(HubFailure.Unreachable, HubFailure.HubTooOld, HubFailure.AppTooOld),
            again,
        )
    }

    @Test
    fun `leaving says so when the token stays`() = runTest {
        val controller = connectedController(this)
        memory.isBroken = true
        controller.leave()
        runCurrent()
        assertEquals(
            connected(HubHealth.Removed).copy(notice = HubNotice.CouldNotForget),
            controller.state.value,
        )
    }

    @Test
    fun `a memory that nobody can read counts as no hub`() = runTest {
        memory.text = "{\"hubId\":"
        assertEquals(HubState.NotConnected(), controller().state.value)
    }

    private fun TestScope.controller() = HubController(hub, memory, backgroundScope, StoppedClock)

    /** A step that the user sees takes a moment, also when the hub is fast. */
    private fun TestScope.settle() {
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    private fun HubController.startPairing(scope: TestScope) {
        open(link.text)
        confirm("Studio")
        scope.settle()
    }

    private fun HubController.type(number: String, scope: TestScope) {
        enter(number)
        scope.runCurrent()
    }

    private fun enterNumber(problem: NumberProblem? = null) =
        HubState.EnterNumber(NEAR, "Studio", END, problem)

    private fun connectedController(scope: TestScope): HubController {
        val controller = scope.controller()
        controller.startPairing(scope)
        controller.type(NUMBER, scope)
        assertEquals(connected(), controller.state.value)
        return controller
    }

    private fun TestScope.pass(minutes: Int = 1) {
        advanceTimeBy(minutes.minutes)
        runCurrent()
    }

    private fun connected(health: HubHealth = HubHealth.Fine) =
        HubState.Connected(NEAR, "1.8.0", health, NOW.takeIf { health != HubHealth.Unknown })
}

private const val NEAR = "192.168.1.5:8750"
private const val NOW = 1_000L
private const val END = NOW + 600
private const val FAR = "hub.local:8750"
private const val TOKEN = "the token"
private const val NUMBER = "012345"
private const val WRONG_NUMBER = "543210"

private val link =
    PairingLink(
        "hub-1",
        listOf(HubAddress("192.168.1.5", 8750), HubAddress("hub.local", 8750)),
        code = "01".repeat(16),
        fingerprint = "a1".repeat(32),
    )

private object StoppedClock : Clock {
    override fun now(): Instant = Instant.fromEpochSeconds(NOW)
}

private class FakeMemory : HubMemory {
    var text: String? = null
    var isBroken = false

    override fun load(): String? = text

    override fun save(text: String): Boolean {
        if (!isBroken) this.text = text
        return !isBroken
    }

    override fun clear(): Boolean {
        if (!isBroken) text = null
        return !isBroken
    }
}

/** A hub without a network. An address that is not in [hellos] does not answer. */
private class FakeHub : HubConnector {
    val hello = HubHello(HubProtocol.PRODUCT, "hub-1", "1.8.0", HubProtocol.VERSION, false)
    var hellos: Map<String, HubAnswer<HubHello>> = mapOf(NEAR to HubAnswer.Ok(hello))
    var silent: String? = null
        set(value) {
            field = value
            hellos = mapOf(NEAR to HubAnswer.Ok(hello), FAR to HubAnswer.Ok(hello))
        }

    var refusal: PairRefusal? = null
    var deviceName = "Studio"
    private var isPaired = false
    private var triesLeft = 3
    var knowsDevice = true
    var isAway = false

    /** It hears the app, but the app does not hear it. */
    var losesAnswers = false
    var leftWith: String? = null
    val calls = mutableListOf<String>()

    override fun connect(address: HubAddress, fingerprint: String): HubConnection {
        assertEquals(link.fingerprint, fingerprint)
        return Connection(address)
    }

    private inner class Connection(override val address: HubAddress) : HubConnection {
        private var isClosed = false

        override suspend fun hello(): HubAnswer<HubHello> {
            call("hello")
            if (address.toString() == silent) awaitCancellation()
            return hellos[address.toString()] ?: HubAnswer.Unreachable
        }

        override suspend fun pair(request: PairRequest): HubAnswer<PairAnswer> {
            call("pair")
            refusal?.let {
                return HubAnswer.CodeRefused(it)
            }
            return HubAnswer.Ok(PairAnswer(TOKEN, deviceName, secondsToConfirm = 600))
        }

        override suspend fun device(token: String): HubAnswer<HubDevice> {
            call("device")
            assertEquals(TOKEN, token)
            return when {
                isAway || losesAnswers -> HubAnswer.Unreachable
                knowsDevice -> HubAnswer.Ok(HubDevice(deviceName, isPaired))
                else -> HubAnswer.UnknownDevice
            }
        }

        override suspend fun confirm(token: String, number: String): HubAnswer<NumberAnswer> {
            call("confirm")
            assertEquals(TOKEN, token)
            if (isAway) return HubAnswer.Unreachable
            if (number == NUMBER) isPaired = true else triesLeft--
            return if (losesAnswers) HubAnswer.Unreachable
            else HubAnswer.Ok(NumberAnswer(number == NUMBER, triesLeft))
        }

        override suspend fun leave(token: String): HubAnswer<Unit> {
            call("leave")
            leftWith = token
            return HubAnswer.Ok(Unit)
        }

        override fun close() {
            isClosed = true
        }

        private fun call(name: String) {
            assertTrue(!isClosed, "The connection is closed")
            calls += name
        }
    }
}
