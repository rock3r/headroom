package dev.sebastiano.headroom.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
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
            // Only a hub that this device is connected to can be updated from here.
            HubAction.UpdateHub,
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
    device: HubUiState,
    actions: HubActions,
    clock: () -> Instant,
    onNewLink: () -> Unit,
    onMove: () -> Unit,
) {
    var asksToLeave by rememberSaveable { mutableStateOf(false) }
    val move = device.move
    val hasWaiting = move != null && move.waiting.isNotEmpty()
    val update = state.update
    val isUpdating = state.isBusyUpdating
    val trouble = state.health.trouble(device.obstacle, update.isOffered).takeUnless { isUpdating }
    Column(
        modifier = Modifier.widthIn(max = 480.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        state.notice?.text?.let { HubWarning(stringResource(it)) }
        if (trouble == null) {
            if (device.tasks.toCheck.isNotEmpty()) {
                HubResetsCheck(device.tasks, device.zone, actions.onResetsAreRight)
            }
            if (update != null) HubUpdateCard(update, state.version, actions.onUpdate)
            if (hasWaiting) HubWaitingAccounts(move, onMove, actions.move.onStart)
            HubOverview(state, isUpdating, actions, clock, onLeave = { asksToLeave = true })
        } else {
            HubCard(trouble, state.address, state.version, state.isChecking) { action ->
                when (action) {
                    HubAction.TryAgain -> actions.onCheck()
                    HubAction.UpdateHub -> actions.onUpdate()
                    HubAction.NewLink -> onNewLink()
                    HubAction.OpenDashboard -> actions.onOpenDashboard(state.address)
                    HubAction.OpenAppSettings -> actions.onOpenAppSettings()
                    HubAction.Leave -> asksToLeave = true
                    // The hub has forgotten this device already, so there is nothing to lose.
                    HubAction.Forget -> actions.onLeave()
                }
            }
            // The card has the button to try again, but it cannot say why the last try failed.
            if (state.health == HubHealth.HubTooOld && update?.state == HubUpdateState.Failed) {
                HubUpdateCard(update, state.version, onUpdate = null)
            }
            if (hasWaiting) HubWaitingAccounts(move, onMove, actions.move.onStart)
        }
        if (asksToLeave) {
            val hasOwn = move?.waiting?.isEmpty() != true
            HubQuestion(
                title = stringResource(R.string.hub_leave_title),
                text =
                    stringResource(
                        if (hasOwn) R.string.hub_leave_body else R.string.hub_leave_body_none,
                    ),
                yes = stringResource(R.string.hub_leave),
                no = stringResource(R.string.hub_cancel),
                onYes = {
                    asksToLeave = false
                    actions.onLeave()
                },
                onNo = { asksToLeave = false },
            )
        }
    }
}

private val HubNotice.text: Int?
    get() =
        when (this) {
            HubNotice.AlreadyConnected -> R.string.hub_already_connected
            HubNotice.CouldNotForget -> R.string.hub_could_not_forget
            HubNotice.UpdateDidNotBegin -> R.string.hub_update_did_not_begin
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
            HubAddressText(state.usedAddress)
            AwayFromHome(state)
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
        // The way through the internet is only for the apps.
        if (state.outside == null) {
            OutlinedButton(
                onClick = { actions.onOpenDashboard(state.address) },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.hub_open_dashboard))
            }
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

/** Says if the app can reach the hub from other networks. Away from home, the address says it. */
@Composable
private fun AwayFromHome(state: HubState.Connected) {
    val name = state.publicName
    if (state.outside != null || (name == null && state.health != HubHealth.Fine)) return
    Text(
        text =
            if (name == null) stringResource(R.string.hub_no_public_name)
            else stringResource(R.string.hub_public_name, name),
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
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
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        HubTroubleText(
            trouble.tone,
            stringResource(trouble.title),
            stringResource(trouble.detail, version ?: "?"),
        ) {
            HubAddressText(address)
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
