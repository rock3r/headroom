package dev.sebastiano.headroom.ui.hub

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.hub.accounts.HubTasks
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubNotice
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.ui.FIXED_NOW
import dev.sebastiano.headroom.ui.HeadroomApp
import dev.sebastiano.headroom.ui.overview.OVERVIEW_LIST_TAG
import dev.sebastiano.headroom.ui.testGraph
import java.time.ZoneOffset
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** What the hub needs from the user: a look at moved resets, a new version, or a new app. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class HubTasksScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val ready = HubUpdate(HubUpdateState.Idle, "1.9.0")
    private val hub =
        HubState.Connected("192.0.2.7:8750", "1.7.0", HubHealth.Fine, FIXED_NOW.epochSeconds)
    private val done = mutableListOf<String>()
    private val actions =
        HubActions(
            onCheck = { done += "check" },
            onUpdate = { done += "update" },
            onResetsAreRight = { done += "right $it" },
        )

    private fun show(hub: HubState, tasks: HubTasks = HubTasks()) {
        rule.setContent {
            HeadroomTheme(dynamicColor = false) {
                HubScreen(
                    HubUiState(hub, tasks = tasks, zone = ZoneOffset.UTC),
                    actions,
                    clock = { FIXED_NOW },
                )
            }
        }
    }

    private fun showApp(tasks: HubTasks) {
        rule.setContent {
            HeadroomTheme(dynamicColor = false) {
                HeadroomApp(graph = testGraph(rule.activity, hubTasks = tasks))
            }
        }
    }

    private fun button(text: String) = rule.onNode(hasText(text) and hasClickAction())

    private fun sees(text: String) = rule.onNodeWithText(text, substring = true).assertExists()

    private fun seesNo(text: String) =
        rule.onNodeWithText(text, substring = true).assertDoesNotExist()

    @Test
    fun `one answer confirms the resets of all moved accounts`() {
        show(hub, tasksToCheck)
        sees("Full reset: 2")
        sees("2 ready, 1 queued")
        rule.onNodeWithText(LONG_RESET).assertExists()
        seesNo("No spare resets")
        val empty = tasksToCheck.toCheck.first { it.account.id == "a" }.account
        seesNo(empty.name)
        button("1 account without spare resets").performScrollTo().performClick()
        sees(empty.name)

        button("The list is right").performScrollTo().performClick()

        assertEquals(listOf("right [b, a]"), done)
    }

    @Test
    fun `a hub that is away takes no answer`() {
        show(hub, tasksToCheck.copy(isLive = false))
        button("The list is right").assertIsNotEnabled()
    }

    @Test
    fun `the overview leads to the check, and back`() {
        showApp(tasksToCheck)
        sees("You moved 2 accounts to your hub")

        button("Check now").performClick()
        rule.onNodeWithTag(HUB_TAG).assertIsDisplayed()
        rule.onNodeWithContentDescription("Back").performClick()

        rule.onNodeWithTag(OVERVIEW_LIST_TAG).assertIsDisplayed()
    }

    @Test
    fun `the overview names the accounts that only a newer app can show`() {
        val new = LiveAccount("n", "tomorrow", "Tomorrow AI", "alex@example.com")
        showApp(HubTasks(unknown = listOf(new, new.copy(id = "m"))))
        sees("Update Headroom to see Tomorrow AI.")
        seesNo("to your hub")
    }

    @Test
    fun `the user updates the hub`() {
        show(hub.copy(update = ready))
        sees("Version 1.9.0 is ready")
        sees("goes back to 1.7.0")

        button("Update hub").performScrollTo().performClick()

        assertEquals(listOf("update"), done)
    }

    @Test
    fun `a hub that knows no newer version offers none`() {
        show(hub.copy(update = HubUpdate(HubUpdateState.Idle)))
        seesNo("Update hub")
    }

    @Test
    fun `a hub that restarts for its update is in no trouble`() {
        show(
            hub.copy(
                health = HubHealth.Unreachable,
                update = HubUpdate(HubUpdateState.Restarting, "1.9.0"),
            ),
        )
        sees("Your hub starts 1.9.0")
        seesNo("The hub does not answer")
    }

    @Test
    fun `a stranger is never hidden by an update`() {
        show(
            hub.copy(
                health = HubHealth.OtherCertificate,
                update = HubUpdate(HubUpdateState.Restarting, "1.9.0"),
            ),
        )
        sees("This may not be your hub")
    }

    @Test
    fun `a failed update says why and can start again`() {
        show(hub.copy(update = HubUpdate(HubUpdateState.Failed, "1.9.0", "The disk is full.")))
        sees("The disk is full.")
        button("Try again").performScrollTo().performClick()
        assertEquals(listOf("update"), done)
    }

    @Test
    fun `an update that did not begin says so`() {
        show(hub.copy(update = ready, notice = HubNotice.UpdateDidNotBegin))
        sees("did not say that it began the update")
    }

    @Test
    fun `a hub that is too old can be updated from here`() {
        show(hub.copy(health = HubHealth.HubTooOld, update = ready))
        button("Update hub").performScrollTo().performClick()
        assertEquals(listOf("update"), done)
    }

    @Test
    fun `without a new version the user must update a hub that is too old`() {
        show(hub.copy(health = HubHealth.HubTooOld))
        sees("Update the hub, then try again.")
        button("Try again").performScrollTo().performClick()
        assertEquals(listOf("check"), done)
    }
}
