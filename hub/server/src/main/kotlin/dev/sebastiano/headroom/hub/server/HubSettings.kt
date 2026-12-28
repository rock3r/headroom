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

    /** Returns false, and changes nothing, when the hub does not offer one of these times. */
    suspend fun change(change: SettingsChange): Boolean = turn.withLock {
        if (change.syncMinutes != null && change.syncMinutes !in syncChoices) return false
        if (change.useResetsMinutes != null && change.useResetsMinutes !in resetChoices)
            return false
        val old = current.value
        val new =
            LiveSettings(
                syncMinutes = change.syncMinutes ?: old.syncMinutes,
                keepLongHistory = change.keepLongHistory ?: old.keepLongHistory,
                useResetsMinutes = change.useResetsMinutes ?: old.useResetsMinutes,
            )
        dao.upsertValues(
            listOf(
                HubValueEntity(SYNC, new.syncMinutes.toString()),
                HubValueEntity(HISTORY, new.keepLongHistory.toString()),
                HubValueEntity(RESETS, new.useResetsMinutes.toString()),
            ),
        )
        current.value = new
        true
    }

    companion object {
        /** In minutes. Zero means that only a person starts a sync. */
        val syncChoices: List<Int> = SyncFrequency.entries.map { it.minutes }

        /** In minutes before a reset expires. Zero means that only a person uses one. */
        val resetChoices: List<Int> = listOf(0, 60, 30, 15, 5)

        private const val SYNC = "syncMinutes"
        private const val HISTORY = "keepLongHistory"
        private const val RESETS = "useResetsMinutes"

        suspend fun load(dao: HubDao): HubSettings {
            val apps = AppSettings()
            val sync = dao.value(SYNC)?.toIntOrNull()?.takeIf { it in syncChoices }
            val history = dao.value(HISTORY)?.toBooleanStrictOrNull()
            val resets = dao.value(RESETS)?.toIntOrNull()?.takeIf { it in resetChoices }
            val saved =
                LiveSettings(
                    syncMinutes = sync ?: apps.syncFrequency.minutes,
                    keepLongHistory = history ?: apps.keepLongHistory,
                    useResetsMinutes = resets ?: 0,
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
