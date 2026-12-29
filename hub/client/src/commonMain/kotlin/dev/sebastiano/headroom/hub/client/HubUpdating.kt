package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Lets the user update the hub that [controller] is connected to, and follows the update until it
 * is over. [HubState.Connected.update] says how far it is. Call it from the thread of the [scope].
 */
public class HubUpdating(
    private val connector: HubConnector,
    private val controller: HubController,
    scope: CoroutineScope,
) {
    init {
        scope.launch {
            controller.state
                .map { (it as? HubState.Connected)?.update?.state?.isInProgress == true }
                .distinctUntilChanged()
                .collectLatest { if (it) follow() }
        }
        scope.launch {
            controller.state
                .map { (it as? HubState.Connected)?.health == HubHealth.Fine }
                .distinctUntilChanged()
                .collectLatest { isFine ->
                    while (isFine) {
                        controller.check(quietly = true)
                        delay(timeBetweenLooks)
                    }
                }
        }
    }

    /** Starts an update to the newest version. It does nothing when one runs already. */
    public fun start() {
        val shown = controller.state.value as? HubState.Connected ?: return
        val hub = controller.paired.hub.value ?: return
        val before = shown.update ?: return
        if (before.state.isInProgress) return
        val begun = HubUpdate(HubUpdateState.Downloading, before.targetVersion)
        controller.saw(Checked(shown.health, shown.version, SeenUpdate(begun)))
        controller.ask(mustFinish = true) {
            val answer = connector.startUpdate(hub)
            val now = (answer as? HubAnswer.Ok)?.value
            when {
                now != null -> Checked(shown.health, shown.version, SeenUpdate(now))
                else ->
                    Checked(
                        if (answer is HubAnswer.Ok) shown.health else answer.toHealth(),
                        shown.version,
                        SeenUpdate(before),
                        HubNotice.UpdateDidNotBegin,
                    )
            }
        }
    }

    private suspend fun follow() {
        var silence = Duration.ZERO
        while (true) {
            delay(pause)
            val health = (controller.state.value as? HubState.Connected)?.health
            silence = if (health == HubHealth.Unreachable) silence + pause else Duration.ZERO
            if (silence < longestSilence) {
                controller.check(quietly = true)
            } else {
                // The hub should be back by now, so its silence is trouble again.
                controller.saw(Checked(HubHealth.Unreachable, update = SeenUpdate(null)))
            }
        }
    }

    private companion object {
        /** The hub itself looks for a new version once a day. */
        val timeBetweenLooks = 6.hours
        val pause = 3.seconds

        /** The hub ends its work in five minutes, and tries the new version for two. */
        val longestSilence = 10.minutes
    }
}

/** This works with a hub that is too old for this app too. */
private suspend fun HubConnector.startUpdate(hub: SavedHub): HubAnswer<HubUpdate?> {
    val connection =
        when (val found = find(hub.addresses, hub.fingerprint, hub.hubId)) {
            is Found.Hub -> found.connection
            is Found.Nothing -> found.old?.let { connect(it.address, hub.fingerprint) }
        }
    return connection?.use { it.update(hub.token, start = true) } ?: HubAnswer.Unreachable
}
