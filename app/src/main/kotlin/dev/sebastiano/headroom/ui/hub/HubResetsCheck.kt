package dev.sebastiano.headroom.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.ProviderAvatar
import dev.sebastiano.headroom.hub.accounts.HubTasks
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.ui.ResetFormatter
import dev.sebastiano.headroom.ui.components.rememberResetFormatter
import dev.sebastiano.headroom.ui.resets.ExpiryList
import java.time.ZoneId

/**
 * The accounts that were moved to the hub with their spare resets, and one answer for them all.
 * Until then, the hub does not use these resets by itself.
 */
@Composable
internal fun HubResetsCheck(
    tasks: HubTasks,
    zone: ZoneId,
    onConfirm: (accountIds: List<String>) -> Unit,
) {
    val formatter = rememberResetFormatter(zone)
    // The accounts with something to check come first.
    val accounts = tasks.toCheck.sortedBy { it.sparePools.isEmpty() }
    HubSurface {
        CardTitle(stringResource(R.string.hub_check_title))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            accounts.forEach { SpareResets(it, formatter) }
        }
        Quiet(stringResource(R.string.hub_check_body))
        Button(
            // Only the accounts that the user sees here.
            onClick = { onConfirm(accounts.map { it.account.id }) },
            enabled = tasks.isLive,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.hub_check_right))
        }
    }
}

private val AccountState.sparePools: List<ResetPool>
    get() = snapshot?.resets?.pools.orEmpty().filter { it.available > 0 }

@Composable
private fun SpareResets(state: AccountState, formatter: ResetFormatter) {
    val account = state.account
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ProviderAvatar(account.provider)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(account.name, style = MaterialTheme.typography.titleSmall)
            if (account.label != account.name) Quiet(account.label)
            if (state.sparePools.isEmpty()) Quiet(stringResource(R.string.hub_check_none))
            state.sparePools.forEach { pool ->
                Text(
                    text =
                        stringResource(
                            if (pool.status == ResetPoolStatus.Queued) R.string.hub_check_queued
                            else R.string.hub_check_pool,
                            pool.label,
                            pool.available,
                        ),
                    style = MaterialTheme.typography.bodyMedium,
                )
                ExpiryList(pool, formatter)
            }
        }
    }
}
