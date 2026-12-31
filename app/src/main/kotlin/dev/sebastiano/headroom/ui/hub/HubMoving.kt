package dev.sebastiano.headroom.ui.hub

import androidx.activity.compose.BackHandler
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.selection.toggleable
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
import dev.sebastiano.headroom.designsystem.ProviderAvatar
import dev.sebastiano.headroom.hub.client.HubMoveStep
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.hub.client.MovedAccountUi
import dev.sebastiano.headroom.hub.client.WaitingAccountUi
import dev.sebastiano.headroom.model.Provider

/** Until it is clear who has the accounts, the user can do nothing else with the hub. */
internal val HubMoveUi.isUnderway: Boolean
    get() = step == HubMoveStep.Sending || step == HubMoveStep.Asking

/** The accounts are on their way. */
@Composable
internal fun HubMoveProgress(move: HubMoveUi, actions: HubMoveActions) {
    val problem = move.problem
    if (move.step == HubMoveStep.Asking && problem != null) {
        HubMoveOpen(stringResource(problem.waiting), move.canGiveUp, actions)
        return
    }
    HubStepColumn(
        title = stringResource(R.string.hub_move_running_title),
        detail = stringResource(R.string.hub_move_running_body),
    ) {
        val isSending = move.step == HubMoveStep.Sending
        HubWaiting(
            stringResource(if (isSending) R.string.hub_move_sending else R.string.hub_move_asking),
        )
        TextButton(
            onClick = actions.onCancel,
            enabled = move.canCancel,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.hub_cancel))
        }
    }
}

/** The hub does not say whether it has the accounts. */
@Composable
private fun HubMoveOpen(why: String, canGiveUp: Boolean, actions: HubMoveActions) {
    var asksToGiveUp by rememberSaveable { mutableStateOf(false) }
    HubColumn {
        HubTroubleText(
            HubTrouble.Tone.Caution,
            stringResource(R.string.hub_move_open_title),
            stringResource(R.string.hub_move_open_body, why),
        )
        Button(onClick = actions.onTryAgain, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.hub_try_again))
        }
        if (canGiveUp) {
            TextButton(onClick = { asksToGiveUp = true }, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.hub_move_give_up))
            }
        }
    }
    if (asksToGiveUp) {
        HubQuestion(
            title = stringResource(R.string.hub_move_give_up_title),
            text = stringResource(R.string.hub_move_give_up_body),
            yes = stringResource(R.string.hub_move_give_up_yes),
            no = stringResource(R.string.hub_move_give_up_no),
            onYes = {
                asksToGiveUp = false
                actions.onGiveUp()
            },
            onNo = { asksToGiveUp = false },
        )
    }
}

/** What a move that is over still has to say, above the page of the hub. */
@Composable
internal fun HubMoveAftermath(move: HubMoveUi, actions: HubMoveActions) {
    if (move.step == HubMoveStep.Removing) {
        if (move.problem == null) {
            HubWaiting(stringResource(R.string.hub_move_removing))
        } else {
            HubTroubleText(
                HubTrouble.Tone.Caution,
                stringResource(R.string.hub_move_left_title),
                stringResource(R.string.hub_move_left_body),
            )
            Button(onClick = actions.onTryAgain, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.hub_try_again))
            }
        }
    }
    if (move.step == HubMoveStep.None && move.moved.isNotEmpty()) {
        HubMoveResult(move.moved, actions.onDone)
    }
    if (move.lostProviders.isNotEmpty()) HubLostMove(move.lostProviders, actions.onHubIsOff)
}

@Composable
private fun HubMoveResult(accounts: List<MovedAccountUi>, onDone: () -> Unit) {
    HubSurface {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                painter = painterResource(HeadroomIcons.Check),
                contentDescription = null,
                tint = MaterialTheme.colorScheme.primary,
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                CardTitle(stringResource(R.string.hub_moved_title))
                Quiet(accounts.map { it.name }.asSentence())
                val known = accounts.filter { it.wasOnHub }.map { it.name }
                if (known.isNotEmpty()) {
                    Quiet(stringResource(R.string.hub_moved_was_there, known.asSentence()))
                }
                accounts.forEach { account ->
                    account.note?.let { note ->
                        Column {
                            Text(account.name, style = MaterialTheme.typography.titleSmall)
                            Quiet(stringResource(note))
                        }
                    }
                }
            }
        }
        TextButton(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.hub_moved_done))
        }
    }
}

/** A hub that nobody can ask may still have accounts of these providers. */
@Composable
private fun HubLostMove(providers: List<String>, onHubIsOff: () -> Unit) {
    var asks by rememberSaveable { mutableStateOf(false) }
    HubTroubleText(
        HubTrouble.Tone.Caution,
        stringResource(R.string.hub_lost_title),
        stringResource(R.string.hub_lost_body, providers.asSentence()),
    )
    OutlinedButton(onClick = { asks = true }, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.hub_lost_off))
    }
    if (asks) {
        HubQuestion(
            title = stringResource(R.string.hub_lost_off_title),
            text = stringResource(R.string.hub_lost_off_body),
            yes = stringResource(R.string.hub_lost_off_yes),
            no = stringResource(R.string.hub_cancel),
            onYes = {
                asks = false
                onHubIsOff()
            },
            onNo = { asks = false },
        )
    }
}

/** The accounts that are still on this device while it has a hub. */
@Composable
internal fun HubWaitingAccounts(
    move: HubMoveUi,
    onMove: () -> Unit,
    onRemove: (Set<String>) -> Unit,
) {
    HubSurface {
        move.problem?.let {
            HubWarning(stringResource(R.string.hub_move_failed, reasonOf(it, move.problemAccount)))
        }
        CardTitle(stringResource(R.string.hub_waiting_title))
        Quiet(stringResource(R.string.hub_waiting_body))
        val (known, new) = move.waiting.partition { it.isOnHub }
        AccountGroup(R.string.hub_new_group, new)
        AccountGroup(R.string.hub_known_group, known)
        if (move.canStart) {
            Text(
                text =
                    stringResource(
                        when {
                            move.isMixed -> R.string.hub_mixed_outcome
                            move.isAllOnHub -> R.string.hub_known_outcome
                            else -> R.string.hub_new_outcome
                        },
                    ),
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(top = 8.dp),
            )
            Button(
                onClick = {
                    if (move.isAllOnHub) onRemove(known.map { it.id }.toSet()) else onMove()
                },
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    stringResource(
                        when {
                            move.isMixed -> R.string.hub_mixed_move
                            move.isAllOnHub -> R.string.hub_known_remove
                            else -> R.string.hub_move
                        },
                    ),
                )
            }
        }
    }
}

/** The accounts for which the same happens, one below the other. */
@Composable
private fun AccountGroup(@StringRes title: Int, accounts: List<WaitingAccountUi>) {
    if (accounts.isEmpty()) return
    Column(
        modifier = Modifier.padding(top = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = stringResource(title),
            style = MaterialTheme.typography.titleSmall,
            color = MaterialTheme.colorScheme.primary,
            modifier = Modifier.semantics { heading() },
        )
        accounts.forEach { account ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Provider.fromId(account.providerId)?.let { ProviderAvatar(it, size = 32.dp) }
                Text(
                    text = account.name,
                    style = MaterialTheme.typography.bodyLarge,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

/** Which accounts go to the hub, and what happens to the others. */
@Composable
internal fun HubMoveChoice(
    accounts: List<WaitingAccountUi>,
    onMove: (Set<String>) -> Unit,
    onClose: () -> Unit,
) {
    var staying by rememberSaveable { mutableStateOf(emptyList<String>()) }
    var asksToRemove by rememberSaveable { mutableStateOf(false) }
    val (left, moving) = accounts.partition { it.id in staying }
    // The hub gets the history of those that it has already, so they are always a part of the move.
    val (known, new) = accounts.partition { it.isOnHub }
    val move = { onMove(moving.map { it.id }.toSet()) }
    BackHandler(onBack = onClose)
    HubStepColumn(
        title = stringResource(R.string.hub_choice_title),
        detail = stringResource(R.string.hub_choice_body),
    ) {
        Column {
            new.forEach { account ->
                AccountToggle(account, isOn = account.id !in staying) { isOn ->
                    staying = if (isOn) staying - account.id else staying + account.id
                }
            }
        }
        if (known.isNotEmpty()) {
            val names = known.map { it.name }.asSentence()
            Quiet(stringResource(R.string.hub_known_choice, names))
        }
        val names = left.map { it.name }.asSentence()
        if (left.isNotEmpty()) HubWarning(stringResource(R.string.hub_choice_left, names))
        Button(
            onClick = { if (left.isEmpty()) move() else asksToRemove = true },
            enabled = moving.isNotEmpty(),
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.hub_choice_move))
        }
        TextButton(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.hub_cancel))
        }
        if (asksToRemove) {
            HubQuestion(
                title = stringResource(R.string.hub_choice_remove_title),
                text = stringResource(R.string.hub_choice_remove_body, names),
                yes = stringResource(R.string.hub_choice_remove_yes),
                no = stringResource(R.string.hub_cancel),
                onYes = {
                    asksToRemove = false
                    move()
                },
                onNo = { asksToRemove = false },
            )
        }
    }
}

@Composable
private fun AccountToggle(
    account: WaitingAccountUi,
    isOn: Boolean,
    onChange: (Boolean) -> Unit,
) {
    Row(
        modifier =
            Modifier.fillMaxWidth()
                .heightIn(min = 56.dp)
                .toggleable(isOn, role = Role.Checkbox, onValueChange = onChange),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Provider.fromId(account.providerId)?.let { ProviderAvatar(it) }
        Text(
            text = account.name,
            style = MaterialTheme.typography.bodyLarge,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
        Checkbox(checked = isOn, onCheckedChange = null)
    }
}

@Composable
internal fun CardTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleMedium,
        modifier =
            Modifier.semantics {
                heading()
                liveRegion = LiveRegionMode.Polite
            },
    )
}

@Composable
internal fun Quiet(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
