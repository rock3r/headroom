package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubConnection
import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubMoveAnswer
import dev.sebastiano.headroom.hub.client.HubMoveRequest
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubResetAnswer
import dev.sebastiano.headroom.hub.client.HubResetRequest
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.transformWhile

internal val pairingLinkToHub =
    PairingLink(
        "hub-1",
        listOf(HubAddress("192.168.1.5", 8750)),
        code = "01".repeat(16),
        fingerprint = "a1".repeat(32),
    )

/** A hub that says yes to everything. */
internal class FakeHub : HubConnector {
    val states = MutableSharedFlow<HubAnswer<LiveState>>(replay = 1)
    val requests = mutableListOf<HubRequest>()
    val signIns = mutableListOf<HubSignInRequest>()
    val histories = mutableListOf<String>()
    val resetRequests = mutableListOf<HubResetRequest>()

    /** What the hub does with a request about a reset. */
    var onReset: suspend (HubResetRequest) -> HubAnswer<HubResetAnswer> = { HubAnswer.Unreachable }
    val moveRequests = mutableListOf<HubMoveRequest>()

    /** What the hub does with a step of a move. */
    var onMove: suspend (HubMoveRequest) -> HubAnswer<HubMoveAnswer> = { HubAnswer.Unreachable }
    var notices = LiveNotices(emptyList())
    val noticesAfter = mutableListOf<Long>()
    var history = LiveHistory(emptyList())
    var isAway = false
    var failingHistories = 0

    suspend fun goAway() {
        isAway = true
        states.emit(HubAnswer.Unreachable)
    }

    override fun connect(outside: OutsideAccess, hubId: String): HubConnection =
        connect(outside.address, "")

    override fun connect(address: HubAddress, fingerprint: String): HubConnection =
        object : HubConnection {
            override val address = address

            override suspend fun hello() =
                if (isAway) HubAnswer.Unreachable
                else
                    HubAnswer.Ok(
                        HubHello(HubProtocol.PRODUCT, "hub-1", "1.8.0", HubProtocol.VERSION, false),
                    )

            override suspend fun pair(request: PairRequest) =
                HubAnswer.Ok(PairAnswer("the token", "Studio", secondsToConfirm = 600))

            override suspend fun device(token: String) =
                HubAnswer.Ok(HubDevice("Studio", paired = true))

            override suspend fun confirm(token: String, number: String) =
                HubAnswer.Ok(NumberAnswer(correct = true, triesLeft = 3))

            override suspend fun leave(token: String) = HubAnswer.Ok(Unit)

            override fun live(token: String): Flow<HubAnswer<LiveState>> = states.transformWhile {
                emit(it)
                it is HubAnswer.Ok
            }

            override suspend fun send(token: String, request: HubRequest): HubAnswer<Boolean> {
                requests += request
                return HubAnswer.Ok(true)
            }

            override suspend fun signIn(token: String, request: HubSignInRequest) =
                HubAnswer.Unreachable.also { signIns += request }

            override suspend fun reset(
                token: String,
                request: HubResetRequest,
            ): HubAnswer<HubResetAnswer> {
                resetRequests += request
                return onReset(request)
            }

            override suspend fun move(
                token: String,
                request: HubMoveRequest,
            ): HubAnswer<HubMoveAnswer> {
                moveRequests += request
                return onMove(request)
            }

            override suspend fun notices(token: String, after: Long): HubAnswer<LiveNotices> {
                noticesAfter += after
                return HubAnswer.Ok(notices)
            }

            override suspend fun history(
                token: String,
                accountId: String,
                windowId: String,
            ): HubAnswer<LiveHistory> {
                histories += "$accountId/$windowId"
                if (failingHistories-- > 0) return HubAnswer.Unreachable
                return HubAnswer.Ok(history)
            }

            override suspend fun update(token: String, start: Boolean) = HubAnswer.Ok(null)

            override fun close(): Unit = Unit
        }
}
