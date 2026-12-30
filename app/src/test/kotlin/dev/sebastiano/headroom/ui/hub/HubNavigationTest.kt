package dev.sebastiano.headroom.ui.hub

import android.content.Intent
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.v2.createEmptyComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.net.toUri
import androidx.test.core.app.ApplicationProvider
import dev.sebastiano.headroom.MainActivity
import dev.sebastiano.headroom.TestHeadroomApplication
import dev.sebastiano.headroom.ui.TEST_PAIRING_LINK
import dev.sebastiano.headroom.ui.overview.OVERVIEW_LIST_TAG
import dev.sebastiano.headroom.ui.settings.SETTINGS_HUB_TAG
import dev.sebastiano.headroom.ui.settings.SETTINGS_TAG
import kotlin.test.assertEquals
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.Robolectric
import org.robolectric.RobolectricTestRunner
import org.robolectric.android.controller.ActivityController
import org.robolectric.annotation.Config

/** The ways to the Hub page: from Settings, and with a pairing link. */
@RunWith(RobolectricTestRunner::class)
@Config(application = TestHeadroomApplication::class, qualifiers = "w411dp-h891dp")
class HubNavigationTest {
    @get:Rule val rule = createEmptyComposeRule()

    private val context = ApplicationProvider.getApplicationContext<TestHeadroomApplication>()
    private val link =
        Intent(Intent.ACTION_VIEW, TEST_PAIRING_LINK.toUri()).addCategory(Intent.CATEGORY_BROWSABLE)

    private fun launch(intent: Intent): ActivityController<MainActivity> =
        Robolectric.buildActivity(MainActivity::class.java, intent).setup().also {
            rule.waitForIdle()
        }

    @Test
    fun `Android opens a pairing link in Headroom`() {
        val found = context.packageManager.resolveActivity(link.setPackage(context.packageName), 0)

        assertEquals(MainActivity::class.java.name, found?.activityInfo?.name)
    }

    @Test
    fun `Settings leads to the hub, and back`() {
        launch(Intent(context, MainActivity::class.java))
        rule.onNodeWithContentDescription("Settings").performClick()
        rule.onNodeWithTag(SETTINGS_HUB_TAG).performClick()
        rule.onNodeWithTag(HUB_TAG).assertIsDisplayed()

        rule.onNodeWithContentDescription("Back").performClick()

        rule.onNodeWithTag(SETTINGS_TAG).assertIsDisplayed()
    }

    @Test
    fun `a pairing link asks before it connects`() {
        launch(link)

        rule.onNodeWithText("Connect to this hub?").assertIsDisplayed()
        rule.onNodeWithText("192.0.2.7:8750").assertIsDisplayed()
    }

    @Test
    fun `an old link does not come back from the recent apps`() {
        launch(link.addFlags(Intent.FLAG_ACTIVITY_LAUNCHED_FROM_HISTORY))

        rule.onNodeWithTag(OVERVIEW_LIST_TAG).assertIsDisplayed()
    }
}
