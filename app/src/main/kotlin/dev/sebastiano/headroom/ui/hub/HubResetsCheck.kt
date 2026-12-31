package dev.sebastiano.headroom.ui.hub

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.material3.Button
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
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
    val (empty, holding) = tasks.toCheck.partition { it.sparePools.isEmpty() }
    HubSurface {
        CardTitle(stringResource(R.string.hub_check_title))
        Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
            holding.forEach { SpareResets(it, formatter) }
            if (empty.isNotEmpty()) WithoutResets(empty)
        }
        Quiet(stringResource(R.string.hub_check_body))
        Button(
            // Only the accounts that are in this list.
            onClick = { onConfirm((holding + empty).map { it.account.id }) },
            enabled = tasks.isLive,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Text(stringResource(R.string.hub_check_right))
        }
    }
}

private val AccountState.sparePools: List<ResetPool>
    get() = snapshot?.resets?.pools.orEmpty().filter { it.available > 0 }

/** There is nothing to check about these, so they are one line until the user opens it. */
@Composable
private fun WithoutResets(accounts: List<AccountState>) {
    var isOpen by rememberSaveable { mutableStateOf(false) }
    val state = stringResource(if (isOpen) R.string.hub_check_open else R.string.hub_check_closed)
    Column {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier =
                Modifier.fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button) { isOpen = !isOpen }
                    .semantics { stateDescription = state },
        ) {
            Text(
                text = pluralStringResource(R.plurals.hub_check_none, accounts.size, accounts.size),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.weight(1f),
            )
            Icon(
                painter = painterResource(HeadroomIcons.ArrowDropDown),
                contentDescription = null,
                modifier = Modifier.rotate(if (isOpen) HALF_TURN else 0f),
            )
        }
        AnimatedVisibility(visible = isOpen) {
            Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                accounts.forEach { AccountName(it) }
            }
        }
    }
}

private const val HALF_TURN = 180f

@Composable
private fun AccountName(state: AccountState) {
    val account = state.account
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        ProviderAvatar(account.provider, size = 32.dp)
        Column {
            Text(account.name, style = MaterialTheme.typography.bodyMedium)
            if (account.label != account.name) Quiet(account.label)
        }
    }
}

@Composable
private fun SpareResets(state: AccountState, formatter: ResetFormatter) {
    val account = state.account
    Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        ProviderAvatar(account.provider)
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(account.name, style = MaterialTheme.typography.titleSmall)
            if (account.label != account.name) Quiet(account.label)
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
