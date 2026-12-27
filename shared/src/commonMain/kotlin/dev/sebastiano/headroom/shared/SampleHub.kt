package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubConnection
import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubFailure
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefusal
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.hub.protocol.ProtocolVersion
import dev.sebastiano.headroom.hub.protocol.pairingNumber
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.first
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
internal fun sampleHub(moment: HubMoment, scope: CoroutineScope): HubController {
    val hub = ScriptedHub(moment.failure)
    val memory = ForgetfulHubMemory(isFull = moment.failure == HubFailure.CouldNotSave)
    val controller = HubController(hub, memory, scope)
    controller.open(sampleLink.text)
    controller.confirm("Studio")
    scope.launch {
        val step = controller.state.first { it !is HubState.Contacting }
        if (step !is HubState.EnterNumber) return@launch
        if (moment.failure == HubFailure.WrongNumber) {
            while (controller.state.value is HubState.EnterNumber) controller.enter(hub.wrongNumber)
        } else if (moment.failure == null || moment.failure == HubFailure.CouldNotSave) {
            controller.enter(hub.number)
        }
        if (moment.health != null) {
            controller.state.first { it is HubState.Connected }
            hub.trouble = moment.health.toFailure()
            controller.check()
        }
    }
    return controller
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

private val sampleLink =
    PairingLink(
        hubId = "sample",
        addresses = listOf(HubAddress("192.168.1.20", 8750)),
        code = "0".repeat(32),
        fingerprint = "0".repeat(64),
    )

/** It answers so that the app runs into [trouble]. */
private class ScriptedHub(var trouble: HubFailure?) : HubConnector {
    var number: String = ""

    val wrongNumber: String
        get() = if (number == "000000") "111111" else "000000"

    override fun connect(address: HubAddress, fingerprint: String): HubConnection =
        Connection(address)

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
            number =
                pairingNumber(
                    sampleLink.hubId,
                    sampleLink.fingerprint,
                    request.code,
                    request.nonce,
                )
            val isLate = trouble == HubFailure.NotApprovedInTime
            return when (trouble) {
                HubFailure.LinkUnknown -> HubAnswer.CodeRefused(PairRefusal.UnknownCode)
                HubFailure.LinkExpired -> HubAnswer.CodeRefused(PairRefusal.ExpiredCode)
                HubFailure.LinkUsed -> HubAnswer.CodeRefused(PairRefusal.UsedCode)
                else -> HubAnswer.Ok(PairAnswer(TOKEN, if (isLate) 0 else MINUTES))
            }
        }

        override suspend fun device(token: String): HubAnswer<HubDevice> =
            if (trouble == HubFailure.Refused) HubAnswer.UnknownDevice
            else HubAnswer.Ok(HubDevice("Studio", approved = trouble != HubFailure.WrongNumber))

        override suspend fun leave(token: String): HubAnswer<Unit> = HubAnswer.Ok(Unit)

        override fun close(): Unit = Unit
    }

    private companion object {
        const val MINUTES = 600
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

    private class Nowhere(override val address: HubAddress) : HubConnection {
        override suspend fun hello() = HubAnswer.Unreachable

        override suspend fun pair(request: PairRequest) = HubAnswer.Unreachable

        override suspend fun device(token: String) = HubAnswer.Unreachable

        override suspend fun leave(token: String) = HubAnswer.Unreachable

        override fun close(): Unit = Unit
    }
}
