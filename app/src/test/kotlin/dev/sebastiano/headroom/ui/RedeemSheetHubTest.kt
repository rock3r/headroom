package dev.sebastiano.headroom.ui

import androidx.activity.ComponentActivity
import androidx.compose.ui.test.hasClickAction
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.v2.createAndroidComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import dev.sebastiano.headroom.designsystem.HeadroomTheme
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.HubResetProblem
import dev.sebastiano.headroom.model.QuotaDisplay
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemIntent
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.prototype.ResetScenarios
import dev.sebastiano.headroom.prototype.ScenarioAccounts
import dev.sebastiano.headroom.ui.components.rememberResetFormatter
import dev.sebastiano.headroom.ui.home.toSummary
import dev.sebastiano.headroom.ui.resets.REDEEM_CONFIRM_TAG
import dev.sebastiano.headroom.ui.resets.RedeemSheet
import java.time.ZoneOffset
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

/** The hub can use no reset although the provider is fine. The sheet then says why. */
@RunWith(RobolectricTestRunner::class)
@Config(qualifiers = "w411dp-h891dp")
class RedeemSheetHubTest {
    @get:Rule val rule = createAndroidComposeRule<ComponentActivity>()

    private var sheets = 0
    private var redeems = 0

    private fun redeemWith(why: HubResetProblem) {
        val availability = ResetScenarios.zaiPools(FIXED_NOW, fiveHour = 0, week = 1)
        val state = ScenarioAccounts.zaiAccount(FIXED_NOW)
        val provider =
            object : ResetProvider {
                override var problem: HubResetProblem? = null

                override fun forSheet(account: Account, shown: ResetAvailability): ResetProvider {
                    sheets++
                    problem = null
                    return this
                }

                override suspend fun availability(account: Account): ResetAvailability =
                    availability

                override suspend fun redeem(
                    account: Account,
                    poolId: String,
                    attemptKey: ResetAttemptKey,
                ): RedeemOutcome {
                    redeems++
                    problem = why
                    return RedeemOutcome.Failed(QuotaErrorKind.Unknown)
                }
            }
        rule.setContent {
            HeadroomTheme(dynamicColor = false) {
                RedeemSheet(
                    account = state.account,
                    summary = state.toSummary(FIXED_NOW, emptyMap(), emptyMap()),
                    availability = availability,
                    provider = provider,
                    intent = RedeemIntent.Use,
                    display = QuotaDisplay.Used,
                    formatter = rememberResetFormatter(ZoneOffset.UTC),
                    onDismiss = {},
                )
            }
        }
        rule.waitForIdle()
        rule.onNodeWithTag(REDEEM_CONFIRM_TAG).performClick()
        rule.waitForIdle()
    }

    private fun click(text: String) {
        rule.onNode(hasText(text) and hasClickAction()).performClick()
        rule.waitForIdle()
    }

    @Test
    fun `a hub that does not answer can be tried again`() {
        redeemWith(HubResetProblem.Away)
        rule.onNodeWithText("Your hub does not answer").assertExists()

        click("Try again")

        assertEquals(2, redeems)
        assertEquals(1, sheets)
    }

    @Test
    fun `after resets that changed the user confirms again`() {
        redeemWith(HubResetProblem.Changed)
        rule.onNodeWithText("Your spare resets have changed").assertExists()

        click("Look again")

        rule.onNodeWithTag(REDEEM_CONFIRM_TAG).assertExists()
        assertEquals(1, redeems)
        assertEquals(2, sheets)
    }
}
