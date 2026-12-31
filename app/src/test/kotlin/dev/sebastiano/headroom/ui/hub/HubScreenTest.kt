package dev.sebastiano.headroom.ui.hub

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertTextContains
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.compose.ui.test.performTextReplacement
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.hub.client.HubFailure
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubNotice
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.NumberProblem
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.ui.FIXED_NOW
import dev.sebastiano.headroom.ui.TEST_PAIRING_LINK
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class HubScreenTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var state by mutableStateOf(HubUiState(HubState.NotConnected(), "Test phone"))
    private val done = mutableListOf<String>()
    private val actions =
        HubActions(
            onScan = { done += "scan" },
            onLink = { text ->
                (PairingLink.parse(text) != null).also { if (it) done += "link" }
            },
            onConfirm = { done += "confirm $it" },
            onNumber = { done += "number $it" },
            onCancel = { done += "cancel" },
            onTryAgain = { done += "again" },
            onCheck = { done += "check" },
            onLeave = { done += "leave" },
            onOpenDashboard = { done += "dashboard $it" },
            onOpenAppSettings = { done += "settings" },
        )

    private fun show(
        hub: HubState,
        obstacle: HubObstacle? = null,
        scanProblem: HubScanProblem? = null,
    ) {
        state = HubUiState(hub, "Test phone", obstacle, scanProblem)
        rule.setContent {
            HeadroomTheme(dynamicColor = false) {
                HubScreen(state, actions, clock = { FIXED_NOW })
            }
        }
    }

    private fun change(hub: HubState) {
        rule.runOnUiThread { state = state.copy(hub = hub) }
        rule.waitForIdle()
    }

    private fun click(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performScrollTo().performClick()
        rule.waitForIdle()
    }

    private fun connected(health: HubHealth, notice: HubNotice? = null) =
        HubState.Connected(ADDRESS, "1.7.0", health, FIXED_NOW.epochSeconds, notice = notice)

    @Test
    fun `away from home the page shows the public name and no dashboard`() {
        show(connected(HubHealth.Fine))
        rule.onNodeWithText("Open dashboard").assertExists()
        rule.onNodeWithText("Away from home: not set up").assertExists()

        val known = connected(HubHealth.Fine).copy(publicName = "hub.example.com")
        change(known)
        rule.onNodeWithText("Away from home: hub.example.com").assertExists()

        change(known.copy(outside = "hub.example.com"))

        rule.onNodeWithText("hub.example.com").assertExists()
        rule.onNodeWithText(ADDRESS).assertDoesNotExist()
        rule.onNodeWithText("Open dashboard").assertDoesNotExist()
    }

    @Test
    fun `without a hub the user can scan the code`() {
        show(HubState.NotConnected())

        click("Scan the code")

        assertEquals(listOf("scan"), done)
    }

    @Test
    fun `a whole link goes on at once`() {
        show(HubState.NotConnected())

        rule.onNodeWithTag(HUB_LINK_FIELD_TAG).performTextInput(TEST_PAIRING_LINK)

        assertEquals(listOf("link"), done)
    }

    @Test
    fun `another text is refused with a reason`() {
        show(HubState.NotConnected())

        rule.onNodeWithTag(HUB_LINK_FIELD_TAG).performTextInput("https://example.com")
        click("Continue")

        rule.onNodeWithText("This is not a pairing link", substring = true).assertExists()
        assertEquals(emptyList(), done)
    }

    @Test
    fun `a code of something else says so`() {
        show(HubState.NotConnected(), scanProblem = HubScanProblem.NotALink)

        rule.onNodeWithText("This is not a code from a hub", substring = true).assertExists()
    }

    @Test
    fun `nothing is contacted before the user has seen the address`() {
        show(HubState.Confirm(listOf(ADDRESS)))
        rule.onNodeWithText(ADDRESS).assertIsDisplayed()
        rule.onNodeWithTag(HUB_NAME_FIELD_TAG).assertTextContains("Test phone")

        rule.onNodeWithTag(HUB_NAME_FIELD_TAG).performTextReplacement("My phone")
        click("Connect")

        assertEquals(listOf("confirm My phone"), done)
    }

    @Test
    fun `the sixth digit sends the number`() {
        show(enterNumber())

        rule.onNodeWithTag(HUB_NUMBER_FIELD_TAG).performTextInput("123 45")
        assertEquals(emptyList(), done)
        rule.onNodeWithTag(HUB_NUMBER_FIELD_TAG).performTextReplacement("123456")

        assertEquals(listOf("number 123456"), done)
        rule.onNodeWithTag(HUB_NUMBER_FIELD_TAG).assertTextContains("123 456")
    }

    @Test
    fun `a wrong number makes room for another one`() {
        show(enterNumber())
        rule.onNodeWithTag(HUB_NUMBER_FIELD_TAG).performTextInput("123456")
        change(enterNumber().copy(isChecking = true))

        change(enterNumber().copy(problem = NumberProblem.WrongWithOneTryLeft))

        rule.onNodeWithText("You can try one more time", substring = true).assertExists()
        rule.onNodeWithTag(HUB_NUMBER_FIELD_TAG).performTextInput("654321")
        assertEquals(listOf("number 123456", "number 654321"), done)
    }

    @Test
    fun `without an answer the same number can go again`() {
        show(enterNumber())
        rule.onNodeWithTag(HUB_NUMBER_FIELD_TAG).performTextInput("123456")
        change(enterNumber().copy(isChecking = true))
        change(enterNumber().copy(problem = NumberProblem.NoAnswer))

        click("Try again")

        assertEquals(listOf("number 123456", "number 123456"), done)
    }

    @Test
    fun `the last minute counts in seconds`() {
        show(enterNumber().copy(endsAt = FIXED_NOW.epochSeconds + 45))

        rule.onNodeWithText("45 seconds left").assertExists()
    }

    @Test
    fun `leaving asks first`() {
        show(connected(HubHealth.Fine))
        rule.onNodeWithText("Connected").assertIsDisplayed()

        click("Leave hub")
        rule.onNodeWithText("Leave the hub?").assertIsDisplayed()
        assertEquals(emptyList(), done)
        rule.onAllNodesWithText("Leave hub").onLast().performClick()

        assertEquals(listOf("leave"), done)
    }

    @Test
    fun `a hub that shows another certificate cannot be tried again`() {
        show(HubState.Failed(ADDRESS, HubFailure.OtherCertificate))

        rule.onNodeWithText("This may not be your hub").assertIsDisplayed()
        rule.onNodeWithText("Try again").assertDoesNotExist()
        rule.onNodeWithText("Open dashboard").assertDoesNotExist()
        click("Use a new link")

        assertEquals(listOf("cancel"), done)
    }

    @Test
    fun `without the local network permission the settings help`() {
        show(HubState.Failed(ADDRESS, HubFailure.Unreachable), HubObstacle.NotAllowed)

        click("Open app settings")

        assertEquals(listOf("settings"), done)
    }

    @Test
    fun `a removed device can take a new link, or change its mind`() {
        show(connected(HubHealth.Removed))

        click("Use a new link")
        rule.onNodeWithText("Connect to your hub").assertIsDisplayed()
        click("Cancel")
        rule.onNodeWithText("This device was removed from the hub").assertIsDisplayed()
        click("Forget this hub")

        assertEquals(listOf("leave"), done)
    }

    @Test
    fun `an opened link does not replace the hub`() {
        show(connected(HubHealth.Fine, HubNotice.AlreadyConnected))

        rule.onNodeWithText("This device has a hub already", substring = true).assertIsDisplayed()
    }

    @Test
    fun `each reason to stop has its own words`() {
        val titles = HubFailure.entries.map { it.trouble(obstacle = null).title }

        assertEquals(titles.size, titles.toSet().size)
    }

    private fun enterNumber() =
        HubState.EnterNumber(ADDRESS, "Test phone", FIXED_NOW.epochSeconds + 600)

    private companion object {
        const val ADDRESS = "192.0.2.7:8750"
    }
}
