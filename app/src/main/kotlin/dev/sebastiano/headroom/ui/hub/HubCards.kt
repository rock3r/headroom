package dev.sebastiano.headroom.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.designsystem.HeadroomIcons

@Composable
internal fun HubSurface(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surfaceContainer,
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            content()
        }
    }
}

/** What is wrong, on a surface of its own, with an icon that says how bad it is. */
@Composable
internal fun HubTroubleText(
    tone: HubTrouble.Tone,
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    more: @Composable () -> Unit = {},
) {
    val colors = MaterialTheme.colorScheme
    HubSurface(modifier) {
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Icon(
                painter =
                    painterResource(
                        if (tone == HubTrouble.Tone.Neutral) HeadroomIcons.Info
                        else HeadroomIcons.Error,
                    ),
                contentDescription = null,
                tint =
                    when (tone) {
                        HubTrouble.Tone.Danger -> colors.error
                        HubTrouble.Tone.Caution -> colors.tertiary
                        HubTrouble.Tone.Neutral -> colors.onSurfaceVariant
                    },
            )
            Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    modifier =
                        Modifier.semantics {
                            heading()
                            liveRegion = LiveRegionMode.Polite
                        },
                )
                Text(
                    text = detail,
                    style = MaterialTheme.typography.bodyLarge,
                    color = colors.onSurfaceVariant,
                )
                more()
            }
        }
    }
}

/** A question before something that the user cannot take back. */
@Composable
internal fun HubQuestion(
    title: String,
    text: String,
    yes: String,
    no: String,
    onYes: () -> Unit,
    onNo: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onNo,
        title = { Text(title) },
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onYes) { Text(yes) } },
        dismissButton = { TextButton(onClick = onNo) { Text(no) } },
    )
}
