package dev.sebastiano.headroom.ui.overview

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.grid.LazyGridScope
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.Immutable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.ui.hub.asSentence

/** What the overview says about the user's hub, besides its accounts. */
@Immutable
data class HubBanners(
    /** How many accounts were moved to the hub and wait until the user checks their resets. */
    val toCheck: Int = 0,
    /** The names of the providers that only a newer Headroom knows. */
    val unknown: List<String> = emptyList(),
    val onOpenHub: () -> Unit = {},
    /** Something waits for the user on the Hub page, so the way there has a badge. */
    val needsUser: Boolean = false,
)

internal fun LazyGridScope.hubBanners(hub: HubBanners) {
    if (hub.toCheck > 0) {
        fullWidth("hub-check") {
            Banner(
                title =
                    pluralStringResource(
                        R.plurals.overview_hub_moved,
                        hub.toCheck,
                        hub.toCheck,
                    ),
                body = pluralStringResource(R.plurals.overview_hub_check, hub.toCheck),
                action = stringResource(R.string.overview_hub_check_now),
                onAction = hub.onOpenHub,
            )
        }
    }
    if (hub.unknown.isNotEmpty()) {
        fullWidth("hub-unknown") {
            Text(
                text = stringResource(R.string.overview_hub_unknown, hub.unknown.asSentence()),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 8.dp),
            )
        }
    }
}

/** One thing that the user should do, with the way to it. */
@Composable
internal fun Banner(
    title: String,
    body: String,
    action: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(20.dp),
        color = MaterialTheme.colorScheme.tertiaryContainer,
        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
    ) {
        Row(
            modifier = Modifier.padding(start = 16.dp, end = 8.dp, top = 10.dp, bottom = 10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(text = title, style = MaterialTheme.typography.titleSmall)
                Text(text = body, style = MaterialTheme.typography.bodySmall)
            }
            TextButton(onClick = onAction) { Text(action) }
        }
    }
}
