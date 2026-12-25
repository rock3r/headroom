package dev.sebastiano.headroom.ui.components

import androidx.compose.material3.LocalContentColor
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import des.c5inco.torph.compose.MorphClip
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.odometer
import des.c5inco.torph.plugins.slot
import dev.sebastiano.headroom.designsystem.animationsEnabled

private val CountdownPlugins = listOf(slot())
private val CountPlugins = listOf(odometer())

/** Only totals roll through intermediate digits. A countdown can change units in a single tick. */
@Composable
internal fun ResetReadout(
    text: String,
    style: TextStyle,
    modifier: Modifier = Modifier,
    roll: Boolean = false,
) {
    TextMorph(
        text = text,
        modifier = modifier,
        style = style,
        color = LocalContentColor.current,
        plugins = if (roll) CountPlugins else CountdownPlugins,
        clip = MorphClip.lineBox(),
        disabled = !animationsEnabled(),
    )
}
