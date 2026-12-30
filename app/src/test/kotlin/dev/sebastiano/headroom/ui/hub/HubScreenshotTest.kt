package dev.sebastiano.headroom.ui.hub

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onRoot
import com.github.takahirom.roborazzi.captureRoboImage
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.NumberProblem
import dev.sebastiano.headroom.ui.FIXED_NOW
import dev.sebastiano.headroom.ui.drawFrame
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.GraphicsMode

/** Pictures of the Hub screen, recorded into `docs/screenshots`, named `hub-*`. */
@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
@Config(qualifiers = "w411dp-h891dp-xxhdpi")
class HubScreenshotTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private fun capture(name: String, hub: HubState, isDark: Boolean = false) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HeadroomTheme(darkTheme = isDark, dynamicColor = false) {
                HubScreen(HubUiState(hub, "Test phone"), HubActions(), clock = { FIXED_NOW })
            }
        }
        repeat(SETTLE_STEPS) {
            rule.mainClock.advanceTimeBy(STEP_MILLIS)
            rule.onRoot().drawFrame()
        }
        val dir = System.getProperty("roborazzi.output.dir") ?: "build/outputs/roborazzi"
        rule.onRoot().captureRoboImage("$dir/hub-$name.png")
    }

    private fun connected(health: HubHealth) =
        HubState.Connected("headroom-hub.local:8750", "1.7.0", health, FIXED_NOW.epochSeconds)

    @Test fun start() = capture("start", HubState.NotConnected())

    @Test fun startDark() = capture("start-dark", HubState.NotConnected(), isDark = true)

    @Test
    fun confirm() =
        capture("confirm", HubState.Confirm(listOf("headroom-hub.local:8750", "192.0.2.7:8750")))

    @Test
    fun number() =
        capture(
            "number",
            HubState.EnterNumber(
                "192.0.2.7:8750",
                "Test phone",
                FIXED_NOW.epochSeconds + 500,
                NumberProblem.Wrong,
            ),
        )

    @Test fun connected() = capture("connected", connected(HubHealth.Fine))

    @Test fun connectedDark() = capture("connected-dark", connected(HubHealth.Fine), isDark = true)

    @Test fun away() = capture("away", connected(HubHealth.Unreachable))

    @Test fun stranger() = capture("stranger", connected(HubHealth.OtherCertificate))

    private companion object {
        const val SETTLE_STEPS = 20
        const val STEP_MILLIS = 50L
    }
}
