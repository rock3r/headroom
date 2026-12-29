package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HelloCheck
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch

internal sealed interface Found {
    /** The caller closes the [connection]. */
    class Hub(
        val connection: HubConnection,
        val version: String,
        val canUpdate: Boolean,
    ) : Found

    /** @property old the right hub, when it is too old for this app. */
    class Nothing(val reason: HubFailure, val old: OldHub? = null) : Found
}

/** It has only the parts that never change, and one of them updates it. */
internal class OldHub(val address: HubAddress, val version: String, val canUpdate: Boolean)

/**
 * Asks all addresses of a hub at the same time, and returns the first one where the right hub
 * answers. It sends no code and no token.
 */
internal suspend fun HubConnector.find(
    addresses: List<HubAddress>,
    fingerprint: String,
    hubId: String,
): Found {
    val connections = addresses.map { connect(it, fingerprint) }
    val failures = arrayOfNulls<HubFailure>(connections.size)
    var right: Found.Hub? = null
    var old: OldHub? = null
    try {
        channelFlow {
            connections.forEachIndexed { index, connection ->
                launch { send(index to connection.hello()) }
            }
        }
            .onEach { (index, answer) ->
                val failure = failureOf(answer, hubId)
                failures[index] = failure
                if (failure == HubFailure.HubTooOld && answer is HubAnswer.Ok) {
                    val hello = answer.value
                    old = OldHub(connections[index].address, hello.hubVersion, hello.canUpdate)
                }
                if (failure == null && answer is HubAnswer.Ok) {
                    right =
                        with(answer.value) { Found.Hub(connections[index], hubVersion, canUpdate) }
                }
            }
            .firstOrNull { right != null }
    } finally {
        connections.filter { it !== right?.connection }.forEach { it.close() }
    }
    // Something else can answer at one of the addresses. That says more than silence does.
    val known = failures.filterNotNull().filter { it != HubFailure.Unreachable }
    val reason = known.firstOrNull() ?: HubFailure.Unreachable
    return right ?: Found.Nothing(reason, old.takeIf { reason == HubFailure.HubTooOld })
}

private fun failureOf(answer: HubAnswer<HubHello>, hubId: String): HubFailure? =
    when (answer) {
        is HubAnswer.Ok ->
            when (answer.value.check(HubProtocol.VERSION, hubId)) {
                HelloCheck.Compatible -> null
                HelloCheck.HubTooOld -> HubFailure.HubTooOld
                HelloCheck.AppTooOld -> HubFailure.AppTooOld
                HelloCheck.OtherHub,
                HelloCheck.NotAHub -> HubFailure.OtherHub
            }
        HubAnswer.Unreachable -> HubFailure.Unreachable
        HubAnswer.OtherCertificate -> HubFailure.OtherCertificate
        HubAnswer.UnknownDevice,
        is HubAnswer.CodeRefused,
        HubAnswer.NotAHub -> HubFailure.OtherHub
    }
