package dev.sebastiano.headroom.ui.stats

import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.unit.Dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.sebastiano.headroom.ui.ResetFormatter
import kotlinx.coroutines.flow.StateFlow

/** Collects the stats only while the tab shows: no stats work off screen. */
@Composable
internal fun StatsTab(
    state: StateFlow<StatsUiState>,
    formatter: ResetFormatter,
    bottomPadding: Dp,
) {
    val stats by state.collectAsStateWithLifecycle()
    StatsScreen(stats, formatter, bottomPadding = bottomPadding)
}
