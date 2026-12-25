package dev.sebastiano.headroom.ui

import androidx.compose.foundation.layout.Column
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.snapshots.Snapshot
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.junit4.v2.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.ui.components.ResetReadout
import dev.sebastiano.headroom.ui.overview.AnimatedPercent
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.GraphicsMode

@RunWith(RobolectricTestRunner::class)
@GraphicsMode(GraphicsMode.Mode.NATIVE)
class ResetReadoutTest {
    @get:Rule val rule = createComposeRule()

    @Test
    fun `interrupted rolls expose only the latest values even before settling`() {
        val tick = mutableIntStateOf(0)
        val times = listOf("1h 01m", "1h 00m", "0h 59m")
        val counts = listOf("9", "10", "27")
        rule.setContent {
            HeadroomTheme(dynamicColor = false) {
                Column {
                    ResetReadout(times[tick.intValue], MaterialTheme.typography.displayMedium)
                    ResetReadout(
                        counts[tick.intValue],
                        MaterialTheme.typography.displaySmall,
                        roll = true,
                    )
                }
            }
        }
        rule.waitForIdle()
        rule.mainClock.autoAdvance = false
        for (index in 1..2) {
            Snapshot.withMutableSnapshot { tick.intValue = index }
            repeat(MID_ROLL_FRAMES) { rule.mainClock.advanceTimeByFrame() }
            rule.onRoot().drawFrame()
            for (labels in listOf(times, counts)) {
                rule.onAllNodesWithText(labels[index]).assertCountEquals(1)
                rule.onAllNodesWithText(labels[index - 1]).assertCountEquals(0)
            }
        }
    }

    @Test
    fun `quota changes expose the target without counting through unrelated percentages`() {
        val percent = mutableIntStateOf(42)
        rule.setContent {
            HeadroomTheme(dynamicColor = false) {
                AnimatedPercent(percent.intValue.toDouble())
            }
        }
        rule.onNodeWithText("42%").assertExists()
        rule.mainClock.autoAdvance = false
        for (target in listOf(100, 7)) {
            Snapshot.withMutableSnapshot { percent.intValue = target }
            repeat(MID_ROLL_FRAMES) { rule.mainClock.advanceTimeByFrame() }
            rule.onNodeWithText("$target%").assertExists()
        }
    }

    @Test
    fun `reduce motion snaps a growing total to its final width`() {
        val count = mutableStateOf("9")
        rule.setContent {
            HeadroomTheme(dynamicColor = false, reduceMotion = true) {
                ResetReadout(count.value, MaterialTheme.typography.displaySmall, roll = true)
            }
        }
        fun width() = rule.onNodeWithText(count.value).fetchSemanticsNode().size.width
        val initial = width()
        rule.mainClock.autoAdvance = false
        Snapshot.withMutableSnapshot { count.value = "100" }
        rule.mainClock.advanceTimeByFrame()
        val first = width()
        rule.mainClock.autoAdvance = true
        assertTrue(first > initial)
        assertEquals(width(), first)
    }

    private companion object {
        const val MID_ROLL_FRAMES = 6
    }
}
