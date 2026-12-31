package dev.sebastiano.headroom.ui.hub

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.onRoot
import androidx.compose.ui.test.performClick
import com.github.takahirom.roborazzi.captureRoboImage
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.hub.accounts.HubTasks
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubMoveProblem
import dev.sebastiano.headroom.hub.client.HubMoveStep
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.MovedAccountUi
import dev.sebastiano.headroom.hub.client.MovingAccountUi
import dev.sebastiano.headroom.hub.client.NumberProblem
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import dev.sebastiano.headroom.ui.FIXED_NOW
import dev.sebastiano.headroom.ui.HeadroomApp
import dev.sebastiano.headroom.ui.drawFrame
import dev.sebastiano.headroom.ui.testGraph
import java.time.ZoneOffset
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

    private fun capture(
        name: String,
        hub: HubState,
        isDark: Boolean = false,
        move: HubMoveUi? = null,
        tasks: HubTasks = HubTasks(),
        before: () -> Unit = {},
    ) {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HeadroomTheme(darkTheme = isDark, dynamicColor = false) {
                HubScreen(
                    HubUiState(
                        hub,
                        "Test phone",
                        move = move,
                        tasks = tasks,
                        zone = ZoneOffset.UTC,
                    ),
                    HubActions(),
                    clock = { FIXED_NOW },
                )
            }
        }
        settle()
        before()
        save(name)
    }

    private fun save(name: String) {
        settle()
        val dir = System.getProperty("roborazzi.output.dir") ?: "build/outputs/roborazzi"
        rule.onRoot().captureRoboImage("$dir/hub-$name.png")
    }

    private fun settle() {
        repeat(SETTLE_STEPS) {
            rule.mainClock.advanceTimeBy(STEP_MILLIS)
            rule.onRoot().drawFrame()
        }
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

    @Test
    fun checkResets() = capture("check-resets", connected(HubHealth.Fine), tasks = tasksToCheck)

    @Test
    fun updateReady() =
        capture(
            "update-ready",
            connected(HubHealth.Fine).copy(update = HubUpdate(HubUpdateState.Idle, "1.9.0")),
        )

    @Test
    fun tooOld() =
        capture(
            "too-old",
            connected(HubHealth.HubTooOld).copy(update = HubUpdate(HubUpdateState.Idle, "1.9.0")),
        )

    @Test
    fun overview() {
        rule.mainClock.autoAdvance = false
        rule.setContent {
            HeadroomTheme(darkTheme = false, dynamicColor = false) {
                HeadroomApp(testGraph(rule.activity, tasksToCheck.toCheck, hubTasks = tasksToCheck))
            }
        }
        save("overview")
    }

    @Test fun waiting() = capture("waiting", connected(HubHealth.Fine), move = waitingMove)

    @Test
    fun known() =
        capture(
            "known",
            connected(HubHealth.Fine),
            move = waitingMove.copy(waiting = waitingMove.waiting.map { it.copy(isOnHub = true) }),
        )

    private val mixedMove =
        waitingMove.copy(waiting = waitingMove.waiting.map { it.copy(isOnHub = it.id != "b") })

    @Test
    fun someKnown() =
        capture(
            "some-known",
            connected(HubHealth.Fine).copy(publicName = "hub.example.com"),
            move = mixedMove,
        )

    @Test
    fun choiceKnown() =
        capture("choice-known", connected(HubHealth.Fine), move = mixedMove) {
            rule.onNodeWithText("Move and remove").performClick()
        }

    @Test
    fun choice() =
        capture("choice", connected(HubHealth.Fine), move = waitingMove) {
            rule.onNodeWithText("Move to hub").performClick()
            rule.mainClock.advanceTimeBy(SETTLE_STEPS * STEP_MILLIS)
            rule.onNodeWithText("Grok").performClick()
        }

    @Test
    fun moveOpen() =
        capture(
            "move-open",
            connected(HubHealth.Unreachable),
            move =
                waitingMove.copy(
                    step = HubMoveStep.Asking,
                    canStart = false,
                    problem = HubMoveProblem.Unreachable,
                ),
        )

    @Test
    fun moved() =
        capture(
            "moved",
            connected(HubHealth.Fine),
            move =
                waitingMove.copy(
                    waiting = emptyList(),
                    moved =
                        listOf(
                            MovedAccountUi("claude", "Claude", "1", false, false, emptyList()),
                            MovedAccountUi("grok", "Grok", "2", true, false, emptyList()),
                            MovedAccountUi("zai", "Z.AI", "3", false, true, emptyList()),
                        ),
                ),
        )

    @Test
    fun moving() =
        capture(
            "moving",
            connected(HubHealth.Fine),
            move =
                waitingMove.copy(
                    step = HubMoveStep.Asking,
                    canStart = false,
                    moving = waitingMove.waiting.map { MovingAccountUi(it.providerId, it.name) },
                ),
        )

    @Test
    fun removed() =
        capture(
            "removed",
            connected(HubHealth.Fine),
            move =
                waitingMove.copy(
                    waiting = emptyList(),
                    moved =
                        waitingMove.waiting.map {
                            MovedAccountUi(it.providerId, it.name, it.id, true, false, emptyList())
                        },
                ),
        )

    private companion object {
        const val SETTLE_STEPS = 20
        const val STEP_MILLIS = 50L
    }
}
