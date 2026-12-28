package dev.sebastiano.headroom.data

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.sqlite.SQLiteException
import dev.sebastiano.headroom.data.db.HeadroomDatabase
import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.data.db.RoomQuotaRepository
import dev.sebastiano.headroom.data.db.RoomResetEventLog
import dev.sebastiano.headroom.data.db.UsagePointEntity
import dev.sebastiano.headroom.data.prefs.DataStoreAlertPreferences
import dev.sebastiano.headroom.data.prefs.DataStorePromptDismissals
import dev.sebastiano.headroom.data.prefs.DataStoreSettingsRepository
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.HistoryRetention
import dev.sebastiano.headroom.model.PromptDismissals
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.SettingsRepository
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.first
import kotlinx.io.IOException

/** The history of one account, as the database has it. */
public class StoredHistory(
    public val points: List<UsagePointEntity>,
    public val events: List<ResetEventEntity>,
)

/**
 * What Headroom keeps on the device: the Room database of accounts, snapshots, history and reset
 * events, and the DataStore files of the settings and the alert switches. Each platform opens it
 * with its own `openHeadroomStorage`, which knows where the files go.
 */
public class HeadroomStorage
internal constructor(
    private val database: HeadroomDatabase,
    settingsStore: DataStore<Preferences>,
    alertStore: DataStore<Preferences>,
    settingsDefaults: AppSettings = AppSettings(),
) {
    public val settings: SettingsRepository =
        DataStoreSettingsRepository(settingsStore, settingsDefaults)

    public val alertPreferences: AlertPreferences = DataStoreAlertPreferences(alertStore)

    /** The prompts the user dismissed, one per account. */
    public val promptDismissals: PromptDismissals = DataStorePromptDismissals(alertStore)

    /** The alert switches as they change, to reschedule alarms when one is flipped. */
    public val alertChanges: Flow<Preferences> = alertStore.data

    /**
     * The repository of the accounts and their latest snapshots. [fetch] reads one account's quotas
     * when it is refreshed.
     */
    public fun accounts(
        fetch: suspend (Account) -> QuotaResult,
        clock: () -> Instant,
        scope: CoroutineScope,
        retention: suspend () -> HistoryRetention = { settings.settings.first().historyRetention },
    ): AccountsRepository =
        RoomQuotaRepository(
            database.quotaDao(),
            database.accountOrderDao(),
            fetch,
            clock,
            scope,
            retention,
        )

    /** The history of resets that happened, for the Stats tab. */
    public fun resetEvents(clock: () -> Instant): ResetEventLog =
        RoomResetEventLog(database.quotaDao(), clock)

    /**
     * All of the usage and reset history of one account, to give it away.
     *
     * @throws IOException when the database cannot be read.
     */
    public suspend fun historyOf(accountId: String): StoredHistory {
        val quotas = database.quotaDao()
        return try {
            StoredHistory(
                points = quotas.pointsBefore(accountId, Long.MAX_VALUE),
                events =
                    quotas.observeResetEvents(Long.MIN_VALUE).first().filter {
                        it.accountId == accountId
                    },
            )
        } catch (failure: SQLiteException) {
            throw IOException("Could not read the history", failure)
        }
    }

    /** Closes the database. */
    public fun close() {
        database.close()
    }
}
