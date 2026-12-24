package dev.sebastiano.headroom.data.prefs

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.stringPreferencesKey
import dev.sebastiano.headroom.data.db.TestDirectory
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.MotionPreference
import dev.sebastiano.headroom.model.OverviewSort
import dev.sebastiano.headroom.model.QuotaDisplay
import dev.sebastiano.headroom.model.SyncFrequency
import dev.sebastiano.headroom.model.ThemeMode
import dev.sebastiano.headroom.model.ThemePalette
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest

class DataStoreSettingsRepositoryTest {
    private val folder = TestDirectory()

    @AfterTest
    fun tearDown() {
        folder.close()
    }

    private fun TestScope.store() =
        PreferenceDataStoreFactory.createWithPath(scope = backgroundScope) {
            folder.path / "settings.preferences_pb"
        }

    @Test
    fun `nothing stored gives the defaults`() = runTest {
        val settings = DataStoreSettingsRepository(store())
        assertEquals(AppSettings(), settings.settings.first())
    }

    @Test
    fun `an app's own default holds until the user chooses`() = runTest {
        val store = store()
        val settings =
            DataStoreSettingsRepository(store, AppSettings(quotaDisplay = QuotaDisplay.Left))
        assertEquals(QuotaDisplay.Left, settings.settings.first().quotaDisplay)
        settings.setQuotaDisplay(QuotaDisplay.Used)
        assertEquals(QuotaDisplay.Used, settings.settings.first().quotaDisplay)
    }

    @Test
    fun `each choice is stored and read back`() = runTest {
        val store = store()
        val settings = DataStoreSettingsRepository(store)
        settings.setQuotaDisplay(QuotaDisplay.Left)
        settings.setSyncFrequency(SyncFrequency.OnOpen)
        settings.setTheme(ThemeMode.Light)
        settings.setMotion(MotionPreference.Reduced)
        settings.setPalette(ThemePalette.Grape)
        settings.setOverviewSort(OverviewSort.MostUsedFirst)
        settings.setRefreshShimmer(false)
        settings.setResetConfetti(false)
        settings.setResetIsland(true)
        settings.setResetExpiryReminders(false)
        settings.setKeepLongHistory(false)
        assertEquals(
            AppSettings(
                QuotaDisplay.Left,
                SyncFrequency.OnOpen,
                theme = ThemeMode.Light,
                motion = MotionPreference.Reduced,
                palette = ThemePalette.Grape,
                overviewSort = OverviewSort.MostUsedFirst,
                refreshShimmer = false,
                resetConfetti = false,
                resetIsland = true,
                resetExpiryReminders = false,
                keepLongHistory = false,
            ),
            DataStoreSettingsRepository(store).settings.first(),
        )
    }

    @Test
    fun `long-term history is on by default and stays off once turned off`() = runTest {
        val store = store()
        val settings = DataStoreSettingsRepository(store)
        assertEquals(true, settings.settings.first().keepLongHistory)
        settings.setKeepLongHistory(false)
        assertEquals(false, DataStoreSettingsRepository(store).settings.first().keepLongHistory)
    }

    @Test
    fun `reset reminders are on by default and stay off once turned off`() = runTest {
        val store = store()
        val settings = DataStoreSettingsRepository(store)
        assertEquals(true, settings.settings.first().resetExpiryReminders)
        settings.setResetExpiryReminders(false)
        assertEquals(
            false,
            DataStoreSettingsRepository(store).settings.first().resetExpiryReminders,
        )
    }

    @Test
    fun `a delight turned off and on again reads as on`() = runTest {
        val store = store()
        val settings = DataStoreSettingsRepository(store)
        settings.setResetConfetti(false)
        settings.setResetConfetti(true)
        assertEquals(true, DataStoreSettingsRepository(store).settings.first().resetConfetti)
    }

    @Test
    fun `the reset island is off by default and stays on once turned on`() = runTest {
        val store = store()
        val settings = DataStoreSettingsRepository(store)
        assertEquals(false, settings.settings.first().resetIsland)
        settings.setResetIsland(true)
        assertEquals(true, DataStoreSettingsRepository(store).settings.first().resetIsland)
        settings.setResetIsland(false)
        assertEquals(false, DataStoreSettingsRepository(store).settings.first().resetIsland)
    }

    @Test
    fun `an unknown stored value falls back to the default`() = runTest {
        val store = store()
        store.edit {
            it[stringPreferencesKey("quota_display")] = "Sideways"
            it[stringPreferencesKey("sync_frequency")] = "Hourly"
            it[stringPreferencesKey("theme")] = "Sepia"
            it[stringPreferencesKey("motion")] = "Wobbly"
            it[stringPreferencesKey("palette")] = "Plaid"
            it[stringPreferencesKey("overview_sort")] = "Alphabetical"
            it[stringPreferencesKey("refresh_shimmer")] = "Sometimes"
            it[stringPreferencesKey("reset_confetti")] = "Maybe"
            it[stringPreferencesKey("reset_island")] = "Perhaps"
            it[stringPreferencesKey("keep_long_history")] = "Mostly"
        }
        assertEquals(AppSettings(), DataStoreSettingsRepository(store).settings.first())
    }
}
