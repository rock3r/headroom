package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HelloCheck
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.onEach
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull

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
internal class OldHub(
    val address: HubAddress,
    val isOutside: Boolean,
    val version: String,
    val canUpdate: Boolean,
)

internal fun HubConnector.connect(old: OldHub, hub: SavedHub): HubConnection =
    if (old.isOutside && hub.outside != null) connect(hub.outside, hub.hubId)
    else connect(old.address, hub.fingerprint)

/** Looks for the hub that this app has paired with, here and through the internet. */
internal suspend fun HubConnector.find(hub: SavedHub): Found =
    findAt(hub.addresses, hub.fingerprint, hub.hubId, hub.outside)

/**
 * Asks all addresses of a hub at the same time, and returns the first one where the right hub
 * answers. It sends no code and no device token.
 *
 * @param outside asked only when no address in this network has the hub, or when they are slow.
 */
internal suspend fun HubConnector.findAt(
    addresses: List<HubAddress>,
    fingerprint: String,
    hubId: String,
    outside: OutsideAccess? = null,
): Found {
    val near = addresses.map { connect(it, fingerprint) }
    val connections = near + listOfNotNull(outside?.let { connect(it, hubId) })
    val failures = arrayOfNulls<HubFailure>(connections.size)
    var right: Found.Hub? = null
    var old: OldHub? = null
    // Not when the answers come, but when it is clear that the hub is not among them.
    val isNotNear = CompletableDeferred<Unit>()
    try {
        channelFlow {
            near.forEachIndexed { index, connection ->
                launch { send(index to connection.hello()) }
            }
            if (outside != null) {
                launch {
                    withTimeoutOrNull(headStart) { isNotNear.await() }
                    send(near.size to connections.last().hello())
                }
            }
        }
            .onEach { (index, answer) ->
                val failure = failureOf(answer, hubId)
                failures[index] = failure
                if (failure == HubFailure.HubTooOld && answer is HubAnswer.Ok) {
                    val hello = answer.value
                    old =
                        old
                            ?: with(connections[index]) {
                                OldHub(address, isOutside, hello.hubVersion, hello.canUpdate)
                            }
                }
                if (failure == null && answer is HubAnswer.Ok) {
                    right =
                        with(answer.value) { Found.Hub(connections[index], hubVersion, canUpdate) }
                } else if (near.indices.all { failures[it] != null }) {
                    isNotNear.complete(Unit)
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

/** In its own network a hub answers much sooner. */
private val headStart = 1.5.seconds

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
