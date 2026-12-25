package dev.sebastiano.headroom.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.FilterChip
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import des.c5inco.torph.compose.MorphClip
import des.c5inco.torph.compose.TextMorph
import des.c5inco.torph.plugins.MaskSide
import des.c5inco.torph.plugins.mask
import des.c5inco.torph.plugins.reveal
import des.c5inco.torph.plugins.slot
import des.c5inco.torph.plugins.wave
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.ui.stats.StatCard

private enum class Sample(val status: String, val usage: String) {
    Session("On pace", "42%"),
    Weekly("Near limit", "89%"),
    Monthly("Limit reached", "100%"),
}

private val effects =
    listOf(
        "Reveal" to listOf(reveal()),
        "Mask" to listOf(mask(from = MaskSide.Auto)),
        "Slot" to listOf(slot()),
        "Wave" to listOf(wave()),
    )

/** Switch windows in Interactive Mode to compare the same change across all four plugins. */
@Preview(widthDp = 411)
@Composable
internal fun TorphPreview() {
    var sample by remember { mutableStateOf(Sample.Session) }
    HeadroomTheme(dynamicColor = false) {
        Surface {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()).padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text("Quota animations", style = MaterialTheme.typography.headlineMedium)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Sample.entries.forEach { option ->
                        FilterChip(
                            selected = option == sample,
                            onClick = { sample = option },
                            label = { Text(option.name) },
                        )
                    }
                }
                effects.forEach { (name, plugins) ->
                    StatCard(title = name) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                        ) {
                            TextMorph(
                                text = sample.status,
                                modifier = Modifier.weight(1f),
                                style = MaterialTheme.typography.titleLarge,
                                color = LocalContentColor.current,
                                plugins = plugins,
                                clip = MorphClip.lineBox(),
                            )
                            TextMorph(
                                text = sample.usage,
                                style = MaterialTheme.typography.displaySmall,
                                color = MaterialTheme.colorScheme.primary,
                                plugins = plugins,
                                clip = MorphClip.lineBox(),
                            )
                        }
                    }
                }
            }
        }
    }
}
