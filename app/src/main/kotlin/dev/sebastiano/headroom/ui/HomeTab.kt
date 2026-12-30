package dev.sebastiano.headroom.ui

import androidx.annotation.DrawableRes
import androidx.annotation.StringRes
import androidx.compose.animation.ContentTransform
import androidx.compose.animation.core.FiniteAnimationSpec
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.togetherWith
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons

/** The three top-level sections. */
enum class HomeTab(
    @StringRes val label: Int,
    @DrawableRes val icon: Int,
    @DrawableRes val selectedIcon: Int,
) {
    Overview(R.string.tab_overview, HeadroomIcons.Dashboard, HeadroomIcons.DashboardFilled),
    Resets(R.string.tab_resets, HeadroomIcons.Monitoring, HeadroomIcons.MonitoringFilled),
    Stats(R.string.tab_stats, HeadroomIcons.PieChart, HeadroomIcons.PieChartFilled),
}

/** The stable test tag for a navigation destination, e.g. "nav-item-overview". */
internal fun navigationItemTag(item: HomeTab): String = "nav-item-${item.name.lowercase()}"

/** With motion reduced, a tab only fades. */
internal fun tabTransform(
    animate: Boolean,
    effects: FiniteAnimationSpec<Float>,
    fast: FiniteAnimationSpec<Float>,
): ContentTransform =
    if (!animate) fadeIn(fast) togetherWith fadeOut(fast)
    else
        (fadeIn(effects) + scaleIn(effects, initialScale = FADE_THROUGH_SCALE)) togetherWith
            fadeOut(fast)

private const val FADE_THROUGH_SCALE = 0.96f
