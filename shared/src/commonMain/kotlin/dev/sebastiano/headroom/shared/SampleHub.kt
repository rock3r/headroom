package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubConnection
import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubFailure
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubMoveRequest
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubResetRequest
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveQuota
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.LiveWindow
import dev.sebastiano.headroom.hub.protocol.LiveWindowKind
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.ProtocolVersion
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.takeWhile
import kotlinx.coroutines.launch

/**
 * What can go wrong with a hub, to look at it without breaking a real one. A name is `pairing-` and
 * a [HubFailure], or `connected-` and a [HubHealth], such as `pairing-link-expired`.
 */
internal class HubMoment private constructor(val failure: HubFailure?, val health: HubHealth?) {
    val name: String
        get() =
            failure?.let { "pairing-${it.name.dashed()}" } ?: "connected-${health?.name?.dashed()}"

    companion object {
        val all: List<HubMoment> =
            HubFailure.entries.map { HubMoment(it, null) } +
                (HubHealth.entries - HubHealth.Unknown).map { HubMoment(null, it) }

        fun named(name: String): HubMoment? = all.find { it.name == name }

        private fun String.dashed() = replace(Regex("(?<=[a-z])[A-Z]"), "-$0").lowercase()
    }
}

/** The name of every [HubMoment]. */
public val hubMomentNames: List<String> = HubMoment.all.map { it.name }

/**
 * Goes to [moment] in the way a user gets there: the app's own code asks a hub that is not there
 * and gives the answers for this moment.
 */
internal fun sampleHub(moment: HubMoment, scope: CoroutineScope): HubLink {
    val hub = ScriptedHub(moment.failure)
    val memory = ForgetfulHubMemory(isFull = moment.failure == HubFailure.CouldNotSave)
    val link = HubLink(hub, memory, ForgetfulHubState(), scope)
    val controller = link.controller
    controller.open(sampleLink.text)
    controller.confirm("Studio")
    scope.launch {
        val step = controller.state.first { it !is HubState.Contacting }
        if (step !is HubState.EnterNumber) return@launch
        if (moment.failure == HubFailure.WrongNumber) {
            controller.state
                .takeWhile { it is HubState.EnterNumber }
                .collect { controller.enter(SAMPLE_NUMBER) }
        } else if (moment.failure in setOf(null, HubFailure.CouldNotSave, HubFailure.Refused)) {
            controller.enter(SAMPLE_NUMBER)
        }
        if (moment.health != null) {
            controller.state.first { it is HubState.Connected }
            hub.trouble = moment.health.toFailure()
            controller.check()
        }
    }
    return link
}

private fun HubHealth.toFailure(): HubFailure? =
    when (this) {
        HubHealth.Unknown,
        HubHealth.Fine -> null
        HubHealth.Unreachable -> HubFailure.Unreachable
        HubHealth.OtherCertificate -> HubFailure.OtherCertificate
        HubHealth.OtherHub -> HubFailure.OtherHub
        HubHealth.HubTooOld -> HubFailure.HubTooOld
        HubHealth.AppTooOld -> HubFailure.AppTooOld
        HubHealth.Removed -> HubFailure.Refused
    }

private const val TOKEN = "sample"
private const val SAMPLE_NUMBER = "123456"

private val sampleLink =
    PairingLink(
        hubId = "sample",
        addresses = listOf(HubAddress("192.168.1.20", 8750)),
        code = "0".repeat(32),
        fingerprint = "0".repeat(64),
    )

/** It answers so that the app runs into [trouble]. */
private class ScriptedHub(var trouble: HubFailure?) : HubConnector {
    private var triesLeft = 3

    override fun connect(address: HubAddress, fingerprint: String): HubConnection =
        Connection(address)

    override fun connect(outside: OutsideAccess, hubId: String): HubConnection =
        Connection(outside.address)

    private inner class Connection(override val address: HubAddress) : HubConnection {
        override suspend fun hello(): HubAnswer<HubHello> {
            val hello = HubHello(HubProtocol.PRODUCT, "sample", "1.8.0", HubProtocol.VERSION, false)
            return when (trouble) {
                HubFailure.Unreachable -> HubAnswer.Unreachable
                HubFailure.OtherCertificate -> HubAnswer.OtherCertificate
                HubFailure.OtherHub -> HubAnswer.Ok(hello.copy(hubId = "other"))
                HubFailure.HubTooOld -> HubAnswer.Ok(hello.copy(protocol = ProtocolVersion(0, 1)))
                HubFailure.AppTooOld ->
                    HubAnswer.Ok(hello.copy(protocol = ProtocolVersion(Int.MAX_VALUE, 0)))
                else -> HubAnswer.Ok(hello)
            }
        }

        override suspend fun pair(request: PairRequest): HubAnswer<PairAnswer> {
            val isLate = trouble == HubFailure.TooLate
            return when (trouble) {
                HubFailure.LinkUnknown -> HubAnswer.CodeRefused(PairRefusal.UnknownCode)
                HubFailure.LinkExpired -> HubAnswer.CodeRefused(PairRefusal.ExpiredCode)
                HubFailure.LinkUsed -> HubAnswer.CodeRefused(PairRefusal.UsedCode)
                else -> HubAnswer.Ok(PairAnswer(TOKEN, "Studio", if (isLate) 0 else SECONDS))
            }
        }

        override suspend fun device(token: String): HubAnswer<HubDevice> =
            if (trouble == HubFailure.Refused) HubAnswer.UnknownDevice
            else HubAnswer.Ok(HubDevice("Studio", paired = trouble != HubFailure.WrongNumber))

        override suspend fun confirm(token: String, number: String): HubAnswer<NumberAnswer> {
            if (trouble == HubFailure.Refused) return HubAnswer.UnknownDevice
            val isRight = trouble != HubFailure.WrongNumber
            if (!isRight) triesLeft--
            return HubAnswer.Ok(NumberAnswer(isRight, triesLeft))
        }

        override suspend fun leave(token: String): HubAnswer<Unit> = HubAnswer.Ok(Unit)

        override fun live(token: String): Flow<HubAnswer<LiveState>> = flow {
            val before = trouble
            if (before == null) emit(HubAnswer.Ok(sampleState()))
            while (trouble == before) delay(1.seconds)
            emit(
                if (trouble == HubFailure.Refused) HubAnswer.UnknownDevice
                else HubAnswer.Unreachable,
            )
        }

        override suspend fun send(token: String, request: HubRequest) = HubAnswer.Ok(true)

        override suspend fun signIn(token: String, request: HubSignInRequest) =
            HubAnswer.Unreachable

        override suspend fun reset(token: String, request: HubResetRequest) = HubAnswer.Unreachable

        override suspend fun move(token: String, request: HubMoveRequest) = HubAnswer.Unreachable

        override suspend fun notices(token: String, after: Long) = HubAnswer.Unreachable

        override suspend fun history(token: String, accountId: String, windowId: String) =
            HubAnswer.Ok(LiveHistory(emptyList()))

        override suspend fun update(token: String, start: Boolean) = HubAnswer.Ok(null)

        override fun close(): Unit = Unit
    }

    private companion object {
        const val SECONDS = 600
    }
}

/** Reaches hubs on this computer only. All others look as if they were off. */
internal class LocalOnlyConnector(private val real: HubConnector) : HubConnector {
    override fun connect(address: HubAddress, fingerprint: String): HubConnection =
        if (address.host == "localhost" || address.host == "127.0.0.1" || address.host == "::1") {
            real.connect(address, fingerprint)
        } else {
            Nowhere(address)
        }

    override fun connect(outside: OutsideAccess, hubId: String): HubConnection =
        Nowhere(outside.address)

    private class Nowhere(override val address: HubAddress) : HubConnection {
        override suspend fun hello() = HubAnswer.Unreachable

        override suspend fun pair(request: PairRequest) = HubAnswer.Unreachable

        override suspend fun device(token: String) = HubAnswer.Unreachable

        override suspend fun confirm(token: String, number: String) = HubAnswer.Unreachable

        override suspend fun leave(token: String) = HubAnswer.Unreachable

        override fun live(token: String) = flowOf(HubAnswer.Unreachable)

        override suspend fun send(token: String, request: HubRequest) = HubAnswer.Unreachable

        override suspend fun signIn(token: String, request: HubSignInRequest) =
            HubAnswer.Unreachable

        override suspend fun reset(token: String, request: HubResetRequest) = HubAnswer.Unreachable

        override suspend fun move(token: String, request: HubMoveRequest) = HubAnswer.Unreachable

        override suspend fun notices(token: String, after: Long) = HubAnswer.Unreachable

        override suspend fun history(token: String, accountId: String, windowId: String) =
            HubAnswer.Unreachable

        override suspend fun update(token: String, start: Boolean) = HubAnswer.Unreachable

        override fun close(): Unit = Unit
    }
}

/** Two accounts to look at. */
private fun sampleState(): LiveState {
    val now = Clock.System.now()
    fun account(id: String, provider: String, name: String, used: Double, days: Int) =
        LiveAccount(
            id = id,
            provider = provider,
            providerName = name,
            label = "alex@example.com",
            quota =
                LiveQuota(
                    fetchedAt = (now - 3.minutes).toEpochMilliseconds(),
                    plan = "Pro",
                    windows =
                        listOf(
                            LiveWindow(
                                id = "seven_day",
                                label = "Weekly",
                                kind = LiveWindowKind.Weekly,
                                usedPercent = used,
                                resetsAt = (now + days.days).toEpochMilliseconds(),
                                lengthSeconds = 7.days.inWholeSeconds,
                            ),
                        ),
                ),
        )
    return LiveState(
        number = 1,
        accounts =
            listOf(
                account("sample-claude", "claude", "Claude", used = 62.0, days = 3),
                account("sample-codex", "codex", "ChatGPT Codex", used = 18.0, days = 5),
            ),
        settings = LiveSettings(syncMinutes = 15, keepLongHistory = true),
        can = setOf(LiveCapability.MOVE_ACCOUNTS),
    )
}
