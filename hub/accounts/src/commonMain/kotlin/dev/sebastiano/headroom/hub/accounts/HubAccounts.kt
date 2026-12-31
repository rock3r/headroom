package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.hub.client.HubView
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LivePoint
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.SettingsRepository
import dev.sebastiano.headroom.model.SyncFrequency
import dev.sebastiano.headroom.model.UsagePoint
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The accounts of the user's hub, in the place of the app's own ones. The hub adds accounts, syncs
 * them and knows their names, so the functions for that do nothing here.
 */
public class HubAccounts(private val live: HubLive, scope: CoroutineScope) : AccountsRepository {
    /** Whether the app has a hub, also when the hub does not answer. */
    public val isOn: Boolean
        get() = live.view.value != null

    public val isOnFlow: Flow<Boolean> = live.view.map { it != null }.distinctUntilChanged()

    /** Whether the accounts change here as they change in the hub. */
    internal val isLive: Boolean
        get() = live.view.value?.isLive == true

    /** Whether the app follows the hub, or tries to while the hub does not answer. */
    internal val isFollowing: Boolean
        get() = live.isFollowing

    /** Who does a sign-in that the user starts on this device. */
    public val signInPlace: SignInPlace
        get() = signInPlace(live.view.value)

    override val accounts: StateFlow<List<AccountState>> =
        live.view
            .map(::accountsOf)
            .stateIn(scope, SharingStarted.Eagerly, accountsOf(live.view.value))

    override suspend fun current(): List<AccountState> = accountsOf(live.view.value)

    /**
     * Returns when the hub has synced. Its answer says only that it will, and the sync itself shows
     * in what it sends after that. Away from home, the user would see two refreshes without this.
     */
    override suspend fun refresh(accountId: String?) {
        fun HubView.isSyncing() = state?.accounts.orEmpty().any { it.isRefreshing }
        val before = live.view.value?.state?.number ?: 0
        if (!live.send(HubRequest.Refresh(accountId))) return
        // Only a live view says something about this sync. The others have an older state.
        withTimeoutOrNull(longestStart) {
            live.view.first { it == null || it.isLive && (it.isSyncing() || it.isAfter(before)) }
        } ?: return
        withTimeoutOrNull(longestSync) {
            live.view.first { it == null || !it.isLive || !it.isSyncing() }
        }
    }

    private fun HubView.isAfter(number: Long) = (state?.number ?: 0) > number

    /** Reads the accounts once, for an app that does not follow the hub now. */
    public suspend fun catchUp(): Boolean = live.catchUp()

    /** Syncs the account, and says whether new numbers came. */
    public suspend fun synced(accountId: String): Boolean {
        fun fetchedAt(view: HubView?) =
            view?.state?.accounts?.find { it.id == accountId }?.quota?.fetchedAt ?: 0
        val before = fetchedAt(live.view.value)
        if (!live.send(HubRequest.Refresh(accountId))) return false
        return withTimeoutOrNull(longestSync) { live.view.first { fetchedAt(it) > before } } != null
    }

    /** @param shown the resets that the user sees, when these are not the newest ones. */
    public fun resetsOf(accountId: String, shown: ResetAvailability? = null): HubResets =
        HubResets(live, accountId, shown)

    /**
     * Read again after each sync that brought new numbers, and when the hub is back. The last
     * points stay while the hub does not answer.
     */
    @OptIn(ExperimentalCoroutinesApi::class)
    override fun history(accountId: String, windowId: String): Flow<List<UsagePoint>> = flow {
        var hasPoints = false
        val reasonsToRead =
            live.view
                .map { view ->
                    val account = view?.state?.accounts?.find { it.id == accountId }
                    account?.quota?.fetchedAt to (view?.isLive == true)
                }
                .distinctUntilChanged()
        emitAll(
            reasonsToRead.transformLatest { (_, isLive) ->
                var pause = shortestPause
                while (isLive || !hasPoints) {
                    val points = live.history(accountId, windowId)?.points
                    if (points != null || !hasPoints) emit(points.orEmpty().map { it.toPoint() })
                    if (points != null) hasPoints = true
                    if (points != null || !isLive) break
                    delay(pause)
                    pause = minOf(pause * 2, longestPause)
                }
            },
        )
    }

    private fun LivePoint.toPoint() =
        UsagePoint(
            Instant.fromEpochMilliseconds(at),
            usedPercent,
            resetsAt?.let(Instant::fromEpochMilliseconds),
        )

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

    private fun accountsOf(view: HubView?): List<AccountState> {
        val canSignIn = LiveCapability.ADD_ACCOUNT in view?.state?.can.orEmpty()
        return view?.state?.accounts.orEmpty().mapNotNull { account ->
            account.toState()?.let {
                it.copy(
                    // Nobody would say when a sync ends that ran as the hub went away.
                    isRefreshing = it.isRefreshing && view?.isLive == true,
                    canLinkService = it.canLinkService && canSignIn,
                )
            }
        }
    }

    private companion object {
        val shortestPause = 1.seconds
        val longestPause = 60.seconds
        val longestSync = 30.seconds

        /** Enough to find the hub again after the device changed its network. */
        val longestStart = 10.seconds
    }
}

/** The app's [own] settings, with those that belong to the hub while there is one. */
public class HubOrOwnSettings(private val own: SettingsRepository, private val live: HubLive) :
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
