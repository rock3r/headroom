package dev.sebastiano.headroom.ui.hub

import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState

/** True when the user can start an update. */
internal val HubUpdate?.isOffered: Boolean
    get() = this != null && targetVersion != null && !state.isInProgress

/** The hub is silent while it restarts, and that is no trouble. Everything else still is. */
internal val HubState.Connected.isBusyUpdating: Boolean
    get() =
        update?.state?.isInProgress == true &&
            health in
                setOf(
                    HubHealth.Fine,
                    HubHealth.Unknown,
                    HubHealth.Unreachable,
                    HubHealth.HubTooOld,
                )

/**
 * Offers a new version of the hub, and shows how its update goes.
 *
 * @param version what the hub runs now.
 * @param onUpdate null when another button on the page does the same.
 */
@Composable
internal fun HubUpdateCard(update: HubUpdate, version: String, onUpdate: (() -> Unit)?) {
    val target = update.targetVersion
    when {
        update.state.isInProgress ->
            HubSurface {
                HubWaiting(update.progress())
                Quiet(stringResource(R.string.hub_update_running_body))
            }
        update.state == HubUpdateState.Failed -> {
            HubTroubleText(
                HubTrouble.Tone.Caution,
                stringResource(R.string.hub_update_failed_title),
                update.message ?: stringResource(R.string.hub_update_failed_body, version),
            )
            if (target != null && onUpdate != null) UpdateButton(R.string.hub_try_again, onUpdate)
        }
        target != null ->
            HubSurface {
                CardTitle(stringResource(R.string.hub_update_ready_title, target))
                Quiet(stringResource(R.string.hub_update_ready_body, version))
                if (onUpdate != null) UpdateButton(R.string.hub_update, onUpdate)
            }
    }
}

@Composable
private fun UpdateButton(label: Int, onUpdate: () -> Unit) {
    Button(onClick = onUpdate, modifier = Modifier.fillMaxWidth()) { Text(stringResource(label)) }
}

/** What the hub does now. */
@Composable
@ReadOnlyComposable
private fun HubUpdate.progress(): String =
    stringResource(
        when (state) {
            HubUpdateState.Downloading -> R.string.hub_update_downloading
            HubUpdateState.Waiting -> R.string.hub_update_waiting
            HubUpdateState.Restarting -> R.string.hub_update_restarting
            // A newer hub can have steps that this Headroom does not know.
            else -> R.string.hub_update_installing
        },
        targetVersion ?: stringResource(R.string.hub_update_new_version),
    )
