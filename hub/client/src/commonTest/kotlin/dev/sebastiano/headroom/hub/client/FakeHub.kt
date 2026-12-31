package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import dev.sebastiano.headroom.hub.protocol.LivePoint
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.transformWhile

internal const val NEAR = "192.168.1.5:8750"
internal const val NOW = 1_000L
internal const val END = NOW + 600
internal const val FAR = "hub.local:8750"
internal const val TOKEN = "the token"
internal const val NUMBER = "012345"
internal const val WRONG_NUMBER = "543210"

internal val link =
    PairingLink(
        "hub-1",
        listOf(HubAddress("192.168.1.5", 8750), HubAddress("hub.local", 8750)),
        code = "01".repeat(16),
        fingerprint = "a1".repeat(32),
    )

internal object StoppedClock : Clock {
    override fun now(): Instant = Instant.fromEpochSeconds(NOW)
}

internal class FakeMemory : HubMemory {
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
internal class FakeHub : HubConnector {
    var hello = HubHello(HubProtocol.PRODUCT, "hub-1", "1.8.0", HubProtocol.VERSION, false)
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
    var outside: OutsideAccess? = null
    var leftWith: String? = null
    var update = HubUpdate(HubUpdateState.Idle)
    var updatesStarted = 0

    /** What the open streams get. */
    val states = MutableSharedFlow<HubAnswer<LiveState>>(replay = 1)

    /** The only answer to the next question for the state, which can come late. */
    var lateState: CompletableDeferred<HubAnswer<LiveState>>? = null
    val requests = mutableListOf<HubRequest>()
    val calls = mutableListOf<String>()

    override fun connect(address: HubAddress, fingerprint: String): HubConnection {
        assertEquals(link.fingerprint, fingerprint)
        return Connection(address)
    }

    override fun connect(outside: OutsideAccess, hubId: String): HubConnection {
        assertEquals(link.hubId, hubId)
        return Connection(outside.address, isOutside = true)
    }

    private inner class Connection(
        override val address: HubAddress,
        override val isOutside: Boolean = false,
    ) : HubConnection {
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
                knowsDevice -> HubAnswer.Ok(HubDevice(deviceName, isPaired, outside = outside))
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

        override fun live(token: String): Flow<HubAnswer<LiveState>> = flow {
            call("live")
            assertEquals(TOKEN, token)
            lateState?.let { late ->
                lateState = null
                emit(late.await())
                return@flow
            }
            if (!knowsDevice) emit(HubAnswer.UnknownDevice)
            else
                emitAll(
                    states.transformWhile {
                        emit(it)
                        it is HubAnswer.Ok
                    },
                )
        }

        override suspend fun send(token: String, request: HubRequest): HubAnswer<Boolean> {
            call("send")
            assertEquals(TOKEN, token)
            requests += request
            return HubAnswer.Ok(true)
        }

        override suspend fun signIn(token: String, request: HubSignInRequest) =
            HubAnswer.Unreachable

        override suspend fun reset(
            token: String,
            request: HubResetRequest,
        ): HubAnswer<HubResetAnswer> {
            call("reset")
            assertEquals(TOKEN, token)
            return HubAnswer.Ok(HubResetAnswer.Refused(ResetRefusalReason.Busy))
        }

        override suspend fun move(
            token: String,
            request: HubMoveRequest,
        ): HubAnswer<HubMoveAnswer> {
            call("move")
            assertEquals(TOKEN, token)
            return HubAnswer.Ok(HubMoveAnswer.NotThere)
        }

        override suspend fun notices(token: String, after: Long): HubAnswer<LiveNotices> {
            call("notices")
            assertEquals(TOKEN, token)
            return HubAnswer.Ok(LiveNotices(emptyList(), isIncomplete = after > 0))
        }

        override suspend fun history(
            token: String,
            accountId: String,
            windowId: String,
        ): HubAnswer<LiveHistory> {
            call("history")
            assertEquals(TOKEN, token)
            return HubAnswer.Ok(LiveHistory(listOf(LivePoint(NOW, 10.0))))
        }

        override suspend fun update(token: String, start: Boolean): HubAnswer<HubUpdate?> {
            call("update")
            assertEquals(TOKEN, token)
            if (isAway) return HubAnswer.Unreachable
            if (start) {
                updatesStarted++
                update = HubUpdate(HubUpdateState.Downloading, update.targetVersion)
            }
            return HubAnswer.Ok(update)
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
