package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.HistoryRetention
import dev.sebastiano.headroom.model.SyncFrequency
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/** What the owner has set for all accounts. Without a choice, it is the same as in the apps. */
internal class HubSettings private constructor(private val dao: HubDao, saved: LiveSettings) {
    private val current = MutableStateFlow(saved)
    private val turn = Mutex()

    val values: StateFlow<LiveSettings> = current.asStateFlow()

    /** Returns false, and changes nothing, when the hub does not offer this time between syncs. */
    suspend fun change(change: SettingsChange): Boolean = turn.withLock {
        if (change.syncMinutes != null && change.syncMinutes !in syncChoices) return false
        val old = current.value
        val new =
            LiveSettings(
                syncMinutes = change.syncMinutes ?: old.syncMinutes,
                keepLongHistory = change.keepLongHistory ?: old.keepLongHistory,
            )
        dao.upsertValues(
            listOf(
                HubValueEntity(SYNC, new.syncMinutes.toString()),
                HubValueEntity(HISTORY, new.keepLongHistory.toString()),
            ),
        )
        current.value = new
        true
    }

    companion object {
        /** In minutes. Zero means that only a person starts a sync. */
        val syncChoices: List<Int> = SyncFrequency.entries.map { it.minutes }

        private const val SYNC = "syncMinutes"
        private const val HISTORY = "keepLongHistory"

        suspend fun load(dao: HubDao): HubSettings {
            val apps = AppSettings()
            val sync = dao.value(SYNC)?.toIntOrNull()?.takeIf { it in syncChoices }
            val history = dao.value(HISTORY)?.toBooleanStrictOrNull()
            val saved =
                LiveSettings(
                    syncMinutes = sync ?: apps.syncFrequency.minutes,
                    keepLongHistory = history ?: apps.keepLongHistory,
                )
            return HubSettings(dao, saved)
        }

        private val SyncFrequency.minutes: Int
            get() = period?.inWholeMinutes?.toInt() ?: 0
    }
}

internal val LiveSettings.syncPeriod: Duration?
    get() = syncMinutes.takeIf { it > 0 }?.minutes

internal val LiveSettings.retention: HistoryRetention
    get() = HistoryRetention.of(keepLongHistory)
