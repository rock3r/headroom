package dev.sebastiano.headroom.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubNotice
import dev.sebastiano.headroom.hub.client.HubState
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay

/** Why the pairing ended, and what helps. */
@Composable
internal fun HubProblem(state: HubState.Failed, obstacle: HubObstacle?, actions: HubActions) {
    HubCard(state.reason.trouble(obstacle), state.address, state.hubVersion) { action ->
        when (action) {
            HubAction.TryAgain -> actions.onTryAgain()
            HubAction.OpenDashboard -> actions.onOpenDashboard(state.address)
            HubAction.OpenAppSettings -> actions.onOpenAppSettings()
            HubAction.NewLink,
            HubAction.Leave,
            HubAction.Forget -> actions.onCancel()
        }
    }
}

/** The hub that this device is connected to, and what is wrong with it. */
@Composable
internal fun HubConnected(
    state: HubState.Connected,
    obstacle: HubObstacle?,
    actions: HubActions,
    clock: () -> Instant,
    onNewLink: () -> Unit,
) {
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    val isUpdating = state.update?.state?.isInProgress == true
    val trouble = state.health.trouble(obstacle).takeUnless { isUpdating }
    Column(
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.notice?.text?.let { HubWarning(stringResource(it)) }
        if (trouble == null) {
            HubOverview(state, isUpdating, actions, clock, onLeave = { asksToLeave = true })
        } else {
            HubCard(trouble, state.address, state.version, state.isChecking) { action ->
                when (action) {
                    HubAction.TryAgain -> actions.onCheck()
                    HubAction.NewLink -> onNewLink()
                    HubAction.OpenDashboard -> actions.onOpenDashboard(state.address)
                    HubAction.OpenAppSettings -> actions.onOpenAppSettings()
                    HubAction.Leave -> asksToLeave = true
                    // The hub has forgotten this device already, so there is nothing to lose.
                    HubAction.Forget -> actions.onLeave()
                }
            }
        }
        if (asksToLeave) {
            LeaveDialog(
                onLeave = {
                    asksToLeave = false
                    actions.onLeave()
                },
                onDismiss = { asksToLeave = false },
            )
        }
    }
}

private val HubNotice.text: Int?
    get() =
        when (this) {
            HubNotice.AlreadyConnected -> R.string.hub_already_connected
            HubNotice.CouldNotForget -> R.string.hub_could_not_forget
            HubNotice.UpdateDidNotBegin,
            HubNotice.NotALink,
            HubNotice.RemoveInDashboard -> null
        }

@Composable
private fun HubOverview(
    state: HubState.Connected,
    isUpdating: Boolean,
    actions: HubActions,
    clock: () -> Instant,
    onLeave: () -> Unit,
) {
    val isFine = state.health == HubHealth.Fine
    val status =
        when {
            isUpdating -> R.string.hub_updating
            isFine -> R.string.hub_connected
            else -> R.string.hub_asking
        }
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubSurface {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Icon(
                    painter =
                        painterResource(if (isFine) HeadroomIcons.Check else HeadroomIcons.Sync),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                )
                Column {
                    Text(
                        text = stringResource(status),
                        style = MaterialTheme.typography.titleMedium,
                        modifier =
                            Modifier.semantics {
                                heading()
                                liveRegion = LiveRegionMode.Polite
                            },
                    )
                    CheckedAt(state.checkedAt, clock)
                }
            }
            HubAddressText(state.address)
            Text(
                text = stringResource(R.string.hub_version, state.version),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        Text(
            text = stringResource(R.string.hub_overview_body),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        OutlinedButton(
            onClick = actions.onCheck,
            enabled = !state.isChecking,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.hub_check_now))
        }
        OutlinedButton(
            onClick = { actions.onOpenDashboard(state.address) },
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.hub_open_dashboard))
        }
        TextButton(
            onClick = onLeave,
            colors =
                ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.hub_leave))
        }
    }
}

/** When the hub answered last. */
@Composable
private fun CheckedAt(seconds: Long?, clock: () -> Instant) {
    val currentClock by rememberUpdatedState(clock)
    var now by remember(seconds) { mutableLongStateOf(clock().epochSeconds) }
    LaunchedEffect(seconds) {
        while (true) {
            delay(refresh)
            now = currentClock().epochSeconds
        }
    }
    val minutes = seconds?.let { ((now - it) / SECONDS_IN_A_MINUTE).toInt() }
    Text(
        text =
            when {
                minutes == null -> stringResource(R.string.hub_not_checked)
                minutes < 1 -> stringResource(R.string.hub_checked_now)
                else -> pluralStringResource(R.plurals.hub_checked_minutes, minutes, minutes)
            },
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}

private val refresh = 15.seconds
private const val SECONDS_IN_A_MINUTE = 60

/** Every trouble looks the same: what it is, where the hub is, and the button that helps. */
@Composable
private fun HubCard(
    trouble: HubTrouble,
    address: String,
    version: String?,
    isBusy: Boolean = false,
    onAction: (HubAction) -> Unit,
) {
    val colors = MaterialTheme.colorScheme
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubSurface {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Icon(
                    painter =
                        painterResource(
                            if (trouble.tone == HubTrouble.Tone.Neutral) HeadroomIcons.Info
                            else HeadroomIcons.Error,
                        ),
                    contentDescription = null,
                    tint =
                        when (trouble.tone) {
                            HubTrouble.Tone.Danger -> colors.error
                            HubTrouble.Tone.Caution -> colors.tertiary
                            HubTrouble.Tone.Neutral -> colors.onSurfaceVariant
                        },
                )
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(
                        text = stringResource(trouble.title),
                        style = MaterialTheme.typography.titleMedium,
                        modifier =
                            Modifier.semantics {
                                heading()
                                liveRegion = LiveRegionMode.Polite
                            },
                    )
                    Text(
                        text = stringResource(trouble.detail, version ?: "?"),
                        style = MaterialTheme.typography.bodyLarge,
                        color = colors.onSurfaceVariant,
                    )
                    HubAddressText(address)
                }
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
            if (isBusy) HubWaiting(stringResource(R.string.hub_asking))
            Button(
                onClick = { onAction(trouble.main) },
                enabled = !isBusy || trouble.main != HubAction.TryAgain,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(trouble.main.label))
            }
            trouble.quiet?.let { quiet ->
                TextButton(onClick = { onAction(quiet) }, modifier = Modifier.fillMaxWidth()) {
                    Text(stringResource(quiet.label))
                }
            }
        }
    }
}

@Composable
private fun HubSurface(content: @Composable () -> Unit) {
    Surface(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}

@Composable
private fun LeaveDialog(onLeave: () -> Unit, onDismiss: () -> Unit) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text(stringResource(R.string.hub_leave_title)) },
        text = { Text(stringResource(R.string.hub_leave_body)) },
        confirmButton = {
            TextButton(onClick = onLeave) { Text(stringResource(R.string.hub_leave)) }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text(stringResource(R.string.hub_cancel)) }
        },
    )
}
