package dev.sebastiano.headroom.ui.hub

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubMoveProblem
import dev.sebastiano.headroom.hub.client.HubMoveStep
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.MovedAccountUi
import dev.sebastiano.headroom.hub.client.MovingAccountUi
import dev.sebastiano.headroom.ui.FIXED_NOW
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** Moving the accounts of this device to the hub, on the Hub screen. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class HubMovingTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private val hub =
        HubState.Connected("192.0.2.7:8750", "1.7.0", HubHealth.Fine, FIXED_NOW.epochSeconds)
    private var state by mutableStateOf(HubUiState(hub))
    private val done = mutableListOf<String>()
    private val actions =
        HubActions(
            onLeave = { done += "leave" },
            move =
                HubMoveActions(
                    onStart = { done += "move ${it.sorted()}" },
                    onCancel = { done += "cancel" },
                    onTryAgain = { done += "again" },
                    onGiveUp = { done += "give up" },
                    onHubIsOff = { done += "off" },
                    onDone = { done += "done" },
                ),
        )

    private fun show(move: HubMoveUi, on: HubState = hub) {
        state = HubUiState(on, move = move)
        rule.setContent {
            HeadroomTheme(dynamicColor = false) {
                HubScreen(state, actions, clock = { FIXED_NOW })
            }
        }
    }

    private fun change(move: HubMoveUi) {
        rule.runOnUiThread { state = state.copy(move = move) }
        rule.waitForIdle()
    }

    private fun click(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
    }

    /** A dialog does not scroll. */
    private fun answer(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    private fun sees(text: String) = rule.onNodeWithText(text, substring = true).assertExists()

    @Test
    fun `all accounts go without another question`() {
        show(waitingMove)
        listOf("Claude", "Grok", "Z.AI").forEach(::sees)

        click("Move to hub")
        click("Move")

        assertEquals(listOf("move [a, b, c]"), done)
        sees("Accounts on this device")
    }

    @Test
    fun `the user hears of the accounts that would be lost before they are`() {
        show(waitingMove)
        click("Move to hub")
        click("Grok")
        sees("also removed from this device: Grok")

        click("Move")
        assertEquals(emptyList(), done)
        answer("Move and remove")

        assertEquals(listOf("move [a, c]"), done)
    }

    @Test
    fun `without an account there is nothing to move`() {
        show(waitingMove)
        click("Move to hub")
        listOf("Claude", "Grok", "Z.AI").forEach(::click)
        rule.onNode(hasText("Move") and hasClickAction()).assertIsNotEnabled()
        click("Cancel")
        sees("Accounts on this device")
    }

    @Test
    fun `accounts that the hub has already are only removed here`() {
        show(waitingMove.copy(waiting = waitingMove.waiting.map { it.copy(isOnHub = true) }))
        sees("Already on your hub")
        rule.onNodeWithText("Not on your hub yet").assertDoesNotExist()
        sees("then removes them from this device")
        rule.onNodeWithText("Move to hub").assertDoesNotExist()
        click("Remove from this device")
        assertEquals(listOf("move [a, b, c]"), done)
    }

    @Test
    fun `the user chooses only among the accounts that are new to the hub`() {
        show(
            waitingMove.copy(waiting = waitingMove.waiting.map { it.copy(isOnHub = it.id != "b") }),
        )
        sees("Not on your hub yet")
        sees("Already on your hub")
        listOf("Claude", "Grok", "Z.AI").forEach(::sees)
        sees("removes all accounts from this device")
        rule.onNodeWithText("Move to hub").assertDoesNotExist()
        click("Move and remove")
        sees("Already on your hub: Claude and Z.AI. Headroom also removes them")
        rule.onNode(hasText("Claude") and hasClickAction()).assertDoesNotExist()

        click("Move")
        assertEquals(listOf("move [a, b, c]"), done)
    }

    @Test
    fun `an older hub gets no button`() {
        show(waitingMove.copy(canStart = false))
        sees("Accounts on this device")
        rule.onNodeWithText("Your hub gets", substring = true).assertDoesNotExist()
        rule.onNodeWithText("Move to hub").assertDoesNotExist()
    }

    @Test
    fun `during a move the user can only cancel, and only before the hub is asked`() {
        show(waitingMove.copy(step = HubMoveStep.Sending, canStart = false))
        rule.onNodeWithText("Leave hub").assertDoesNotExist()
        click("Cancel")
        assertEquals(listOf("cancel"), done)

        change(waitingMove.copy(step = HubMoveStep.Asking, canStart = false))
        sees("Waiting for the hub to take them over")
        rule.onNode(hasText("Cancel") and hasClickAction()).assertIsNotEnabled()
    }

    @Test
    fun `who stops waiting hears first what it costs`() {
        show(
            waitingMove.copy(
                step = HubMoveStep.Asking,
                canStart = false,
                problem = HubMoveProblem.Unreachable,
            ),
        )
        sees("Your hub does not answer. It may have your accounts already")
        click("Try again")
        click("Stop waiting")
        answer("Keep waiting")
        assertEquals(listOf("again"), done)
        click("Stop waiting")
        answer("Remove from this device")
        assertEquals(listOf("again", "give up"), done)
    }

    @Test
    fun `a move that failed says why`() {
        show(waitingMove.copy(problem = HubMoveProblem.Busy, problemAccount = "Grok"))
        sees("Your accounts were not moved. Grok: the hub uses a spare reset right now.")
    }

    @Test
    fun `who loses the hub during a move hears that the accounts are still here`() {
        show(
            waitingMove.copy(canStart = false, problem = HubMoveProblem.Unreachable),
            on =
                HubState.Connected(
                    "192.0.2.7:8750",
                    "1.7.0",
                    HubHealth.Unreachable,
                    FIXED_NOW.epochSeconds,
                ),
        )
        sees("The hub does not answer")
        sees("Your accounts were not moved. The hub did not answer.")
        sees("Accounts on this device")
        rule.onNodeWithText("Move to hub").assertDoesNotExist()
    }

    @Test
    fun `the result tells what is special about an account`() {
        show(
            waitingMove.copy(
                waiting = emptyList(),
                moved =
                    listOf(
                        MovedAccountUi("claude", "Claude", "1", false, false, emptyList()),
                        MovedAccountUi("grok", "Grok", "2", true, false, emptyList()),
                    ),
            ),
        )
        sees("Your hub has your accounts")
        sees("Claude")
        sees("Already on your hub")
        // The result has the page for itself.
        rule.onNodeWithText("Leave hub").assertDoesNotExist()
        click("Done")
        assertEquals(listOf("done"), done)
        change(waitingMove.copy(waiting = emptyList()))

        // Nothing waits here any more, so leaving costs more.
        click("Leave hub")
        sees("No accounts are left on this device")
    }

    @Test
    fun `the move shows only its own accounts from the start to the result`() {
        val going = listOf(MovingAccountUi("claude", "Claude"))
        show(waitingMove.copy(step = HubMoveStep.Sending, canStart = false, moving = going))
        sees("Claude")
        rule.onNodeWithText("Grok").assertDoesNotExist()

        change(
            waitingMove.copy(
                step = HubMoveStep.Removing,
                canStart = false,
                waiting = emptyList(),
                moving = going,
            ),
        )
        sees("Removing the old sign-ins from this device")
        rule.onNodeWithText("Leave hub").assertDoesNotExist()

        val moved = MovedAccountUi("claude", "Claude", "1", true, false, emptyList())
        change(waitingMove.copy(waiting = emptyList(), moved = listOf(moved)))
        sees("Accounts removed from this device")
        rule.onNodeWithText("Already on your hub").assertDoesNotExist()
        rule.onNodeWithContentDescription("Back").performClick()
        assertEquals(listOf("done"), done)
    }

    @Test
    fun `the resets of a lost move stay alone until the user is sure, also without a hub`() {
        show(
            waitingMove.copy(waiting = emptyList(), lostProviders = listOf("Claude", "Grok")),
            on = HubState.NotConnected(),
        )
        sees("your accounts of Claude and Grok")
        click("The hub is off for good")
        answer("It is off for good")
        assertEquals(listOf("off"), done)
    }

    @Test
    fun `old sign-ins that stay can be removed again`() {
        show(
            waitingMove.copy(
                step = HubMoveStep.Removing,
                waiting = emptyList(),
                problem = HubMoveProblem.CouldNotRemove,
            ),
        )
        sees("Old sign-ins are still on this device")
        click("Try again")
        assertEquals(listOf("again"), done)
    }
}
