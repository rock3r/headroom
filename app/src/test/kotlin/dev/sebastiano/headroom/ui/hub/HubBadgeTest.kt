package dev.sebastiano.headroom.ui.hub

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.ui.Modifier
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.unit.dp
import com.github.takahirom.roborazzi.captureRoboImage
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.ui.SettingsButton
import dev.sebastiano.headroom.ui.settings.HubRow
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** The badges on the way to the Hub page. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HubBadgeTest {
    @get:Rule val rule = createComposeRule()

    private fun show(needsUser: Boolean) {
        rule.setContent {
            HeadroomTheme {
                Column(
                    modifier =
                        Modifier.background(MaterialTheme.colorScheme.background).padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    SettingsButton(onClick = {}, reveal = null, needsUser = needsUser)
                    HubRow(
                        hub = HubState.Connected("hub.local:8750", "1.7.0", HubHealth.Fine),
                        onOpen = {},
                        needsUser = needsUser,
                    )
                }
            }
        }
    }

    @Test
    fun `the way to the hub says that something waits there`() {
        show(needsUser = true)
        rule.onNodeWithContentDescription("Settings, action needed").assertIsDisplayed()
        rule.onNodeWithContentDescription("Action needed").assertIsDisplayed()
        val dir = System.getProperty("roborazzi.output.dir") ?: "build/outputs/roborazzi"
        rule.onRoot().captureRoboImage("$dir/hub-badge.png")
    }

    @Test
    fun `nothing is marked when nothing waits`() {
        show(needsUser = false)
        rule.onNodeWithContentDescription("Settings").assertIsDisplayed()
        rule.onNodeWithContentDescription("Action needed").assertDoesNotExist()
    }
}
