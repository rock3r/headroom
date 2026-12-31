package dev.sebastiano.headroom.ui.hub

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
import dev.sebastiano.headroom.designsystem.ProviderAvatar
import dev.sebastiano.headroom.hub.client.HubMoveStep
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.model.Provider

/** The accounts are on their way. [HubMoveDone] has the same rows at the same place. */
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
        AccountRows(move.moving.map { AccountRow(it.providerId, it.name) })
        HubWaiting(
            stringResource(
                when (move.step) {
                    HubMoveStep.Sending -> R.string.hub_move_sending
                    HubMoveStep.Removing -> R.string.hub_move_removing
                    else -> R.string.hub_move_asking
                },
            ),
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

/** How the move ended. After it, the user is back on the page of the hub. */
@Composable
internal fun HubMoveDone(move: HubMoveUi, onDone: () -> Unit) {
    BackHandler(onBack = onDone)
    val hadAll = move.hadHubAll
    HubStepColumn(
        title =
            stringResource(
                if (hadAll) R.string.hub_move_removed_title else R.string.hub_moved_title,
            ),
        detail =
            stringResource(if (hadAll) R.string.hub_move_removed_body else R.string.hub_moved_body),
    ) {
        AccountRows(
            move.moved.map { account ->
                val wasThere = R.string.hub_known_group.takeIf { account.wasOnHub && !hadAll }
                val note = (account.note ?: wasThere)?.let { stringResource(it) }
                AccountRow(account.providerId, account.name, note, isDone = !account.isUnsure)
            },
        )
        Button(onClick = onDone, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.hub_moved_done))
        }
    }
}

private class AccountRow(
    val providerId: String,
    val name: String,
    val note: String? = null,
    val isDone: Boolean = false,
)

@Composable
private fun AccountRows(rows: List<AccountRow>) {
    Column(
        modifier = Modifier.padding(vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        rows.forEach { row ->
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Provider.fromId(row.providerId)?.let { ProviderAvatar(it, size = 32.dp) }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = row.name,
                        style = MaterialTheme.typography.bodyLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    row.note?.let { Quiet(it) }
                }
                if (row.isDone) {
                    // The title says it already.
                    Icon(
                        painter = painterResource(HeadroomIcons.Check),
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary,
                    )
                }
            }
        }
    }
}
