package dev.sebastiano.headroom.ui.settings

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.material3.Badge
import androidx.compose.material3.Icon
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubState

const val SETTINGS_HUB_TAG: String = "settings-hub"

/** Opens the Hub screen, and says how the user's hub does. */
@Composable
internal fun HubRow(
    hub: HubState,
    onOpen: () -> Unit,
    modifier: Modifier = Modifier,
    index: Int = 0,
    count: Int = 1,
    needsUser: Boolean = false,
) {
    SettingsRow(
        headline = stringResource(R.string.hub_title),
        action = RowAction.Click(onOpen),
        index = index,
        count = count,
        supporting = summary(hub),
        trailing = {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                if (needsUser) {
                    val needed = stringResource(R.string.settings_hub_needed)
                    Badge(Modifier.semantics { contentDescription = needed })
                }
                Icon(
                    painter = painterResource(HeadroomIcons.ChevronRight),
                    contentDescription = null,
                )
            }
        },
        modifier = modifier.testTag(SETTINGS_HUB_TAG),
    )
}

@Composable
@ReadOnlyComposable
private fun summary(hub: HubState): String =
    if (hub !is HubState.Connected) stringResource(R.string.settings_hub_none)
    else
        when (hub.health) {
            HubHealth.Unknown,
            HubHealth.Fine -> stringResource(R.string.settings_hub_connected, hub.address)
            HubHealth.Unreachable -> stringResource(R.string.settings_hub_away)
            else -> stringResource(R.string.settings_hub_trouble)
        }
