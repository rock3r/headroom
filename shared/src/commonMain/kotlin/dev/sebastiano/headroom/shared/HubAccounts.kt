package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubView
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.SettingsRepository
import dev.sebastiano.headroom.model.SyncFrequency
import dev.sebastiano.headroom.model.UsagePoint
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.stateIn

/**
 * The accounts of the user's hub, in the place of the app's own ones. The hub adds accounts, syncs
 * them and knows their names, so the functions for that do nothing here.
 */
internal class HubAccounts(private val live: HubLive, scope: CoroutineScope) : AccountsRepository {
    /** Whether the app has a hub, also when the hub does not answer. */
    val isOn: Boolean
        get() = live.view.value != null

    val isOnFlow: Flow<Boolean> = live.view.map { it != null }.distinctUntilChanged()

    override val accounts: StateFlow<List<AccountState>> =
        live.view
            .map(::accountsOf)
            .stateIn(scope, SharingStarted.Eagerly, accountsOf(live.view.value))

    override suspend fun current(): List<AccountState> = accountsOf(live.view.value)

    override suspend fun refresh(accountId: String?) {
        live.send(HubRequest.Refresh(accountId))
    }

    /** Read again after each sync that brought new numbers. */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun history(accountId: String, windowId: String): Flow<List<UsagePoint>> =
        accounts
            .map { all -> all.find { it.account.id == accountId }?.snapshot?.fetchedAt }
            .distinctUntilChanged()
            .mapLatest {
                live.history(accountId, windowId)?.points.orEmpty().map { point ->
                    UsagePoint(
                        Instant.fromEpochMilliseconds(point.at),
                        point.usedPercent,
                        point.resetsAt?.let(Instant::fromEpochMilliseconds),
                    )
                }
            }

    override suspend fun removeAccount(accountId: String) {
        live.send(HubRequest.Remove(accountId))
    }

    override suspend fun renameAccount(accountId: String, nickname: String?) {
        live.send(HubRequest.Rename(accountId, nickname.orEmpty()))
    }

    override suspend fun reorderAccounts(orderedIds: List<String>) {
        live.send(HubRequest.Sort(orderedIds))
    }

    override suspend fun addAccount(account: Account): Unit = Unit

    override suspend fun storeSnapshot(snapshot: QuotaSnapshot): Unit = Unit

    override suspend fun relabelAccount(accountId: String, label: String): Unit = Unit

    private fun accountsOf(view: HubView?): List<AccountState> =
        view?.state?.accounts.orEmpty().mapNotNull { account ->
            // Nobody would say when a sync ends that ran as the hub went away.
            account.toState()?.let {
                it.copy(isRefreshing = it.isRefreshing && view?.isLive == true)
            }
        }
}

/** The app's [own] settings, with those that belong to the hub while there is one. */
internal class HubOrOwnSettings(private val own: SettingsRepository, private val live: HubLive) :
    SettingsRepository by own {
    override val settings: Flow<AppSettings> =
        combine(own.settings, live.view.map { it?.state?.settings }.distinctUntilChanged()) {
            own,
            hub ->
            if (hub == null) own else own.with(hub)
        }

    override suspend fun setSyncFrequency(frequency: SyncFrequency) {
        if (live.view.value == null) own.setSyncFrequency(frequency)
        else change(SettingsChange(syncMinutes = frequency.minutes))
    }

    override suspend fun setKeepLongHistory(enabled: Boolean) {
        if (live.view.value == null) own.setKeepLongHistory(enabled)
        else change(SettingsChange(keepLongHistory = enabled))
    }

    private suspend fun change(change: SettingsChange) {
        live.send(HubRequest.Settings(change))
    }

    private fun AppSettings.with(hub: LiveSettings) =
        copy(
            // A newer hub can have a time that this app does not know. It then shows its own.
            syncFrequency =
                SyncFrequency.entries.find { it.minutes == hub.syncMinutes } ?: syncFrequency,
            keepLongHistory = hub.keepLongHistory,
        )
}

/** How the hub counts it: 0 for "only when I open Headroom". */
private val SyncFrequency.minutes: Int
    get() = period?.inWholeMinutes?.toInt() ?: 0
