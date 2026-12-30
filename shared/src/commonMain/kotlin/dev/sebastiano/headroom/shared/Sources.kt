package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.hub.accounts.HubAccounts
import dev.sebastiano.headroom.hub.accounts.HubResets
import dev.sebastiano.headroom.hub.accounts.MoveKeeper
import dev.sebastiano.headroom.hub.accounts.SignInPlace
import dev.sebastiano.headroom.hub.accounts.loadedAccounts
import dev.sebastiano.headroom.hub.accounts.without
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.DemoData
import dev.sebastiano.headroom.model.DemoUsage
import dev.sebastiano.headroom.model.FakeQuotaRepository
import dev.sebastiano.headroom.model.InMemorySettingsRepository
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.ResetEvent
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.SettingsRepository
import dev.sebastiano.headroom.model.UsagePoint
import dev.sebastiano.headroom.model.stats.ResetPeaks
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone

/**
 * The real accounts and their history, or, while no account is signed in, the demo ones, as the
 * Android app shows them: demo usage history, demo reset peaks and demo reset events.
 */
@OptIn(ExperimentalCoroutinesApi::class)
internal class Sources(
    private val own: AccountsRepository,
    private val events: ResetEventLog,
    private val clock: () -> Instant,
    private val zone: () -> TimeZone,
    private val settings: SettingsRepository = InMemorySettingsRepository(),
    private val hub: HubAccounts? = null,
    val moves: MoveKeeper = MoveKeeper(),
) {
    private val demo = FakeQuotaRepository(clock)

    /** Whose accounts the app shows. */
    enum class Origin {
        Demo,
        Own,
        Hub,
    }

    private class Shown(val accounts: List<AccountState>, val origin: Origin)

    private val shown: Flow<Shown> =
        (hub?.isOnFlow ?: flowOf(false)).flatMapLatest { isHub ->
            if (hub != null && isHub) hub.accounts.map { Shown(it, Origin.Hub) }
            else
                combine(
                    own.loadedAccounts(),
                    demo.accounts,
                    moves.current,
                ) { allAccounts, demoAccounts, move ->
                    val ownAccounts = allAccounts.without(move?.removing.orEmpty())
                    if (ownAccounts.isEmpty()) Shown(demoAccounts, Origin.Demo)
                    else Shown(ownAccounts, Origin.Own)
                }
        }

    /** What to watch for whatever depends on the source, as the user can connect to a hub. */
    val origin: Flow<Origin> = shown.map { it.origin }.distinctUntilChanged()

    /**
     * True now if the user's hub has the accounts. The app's own accounts then wait: nothing syncs
     * them, and nothing uses their resets.
     */
    val isHub: Boolean
        get() = hub?.isOn == true

    /** The hub's accounts, or the app's own ones without a hub. Never the demo ones. */
    val real: AccountsRepository
        get() = hub?.takeIf { it.isOn } ?: own

    val isDemo: Flow<Boolean> = origin.map { it == Origin.Demo }.distinctUntilChanged()

    val accounts: Flow<List<AccountState>> = shown.map { it.accounts }.distinctUntilChanged()

    /** The accounts shown now. */
    suspend fun current(): List<AccountState> =
        if (isHub) real.current() else own.current().ifEmpty { demo.current() }

    /** The accounts whose resets the user can use here: never the demo ones. */
    suspend fun resettable(): List<AccountState> = real.current()

    /** Uses a reset of this account through the hub, or null without a hub. */
    fun hubResets(accountId: String): HubResets? = hub?.takeIf { it.isOn }?.resetsOf(accountId)

    /** The Mac opens the dashboard of a hub that does not let it sign in. */
    fun signInPlace(): SignInPlace = if (isHub) SignInPlace.Hub else SignInPlace.Own

    /** Syncs an account of the hub, and says whether new numbers came. */
    suspend fun syncOnHub(accountId: String): Boolean = hub?.synced(accountId) == true

    suspend fun refresh(accountId: String?) {
        if (!isHub && own.current().isEmpty()) demo.refresh(accountId) else real.refresh(accountId)
    }

    /** Whether the user keeps a year of history rather than the short-term retention. */
    val keepLongHistory: Flow<Boolean> =
        settings.settings.map { it.keepLongHistory }.distinctUntilChanged()

    /** The usage history of [window], oldest point first. */
    fun history(accountId: String, window: QuotaWindow): Flow<List<UsagePoint>> =
        combine(
                origin,
                settings.settings.map { it.historyRetention }.distinctUntilChanged(),
            ) { origin, retention ->
                origin to retention
            }
            .flatMapLatest { (origin, retention) ->
                if (origin == Origin.Demo) {
                    flowOf(
                        DemoUsage.points(
                            window,
                            DemoData.resetPeaks(accountId, window.id),
                            clock(),
                            zone(),
                            retention,
                        ),
                    )
                } else {
                    repository(origin).history(accountId, window.id)
                }
            }

    /** How much of the window was used when it reset, oldest first. */
    fun resetPeaks(accountId: String, windowId: String): Flow<List<Double>> =
        origin.flatMapLatest { origin ->
            if (origin == Origin.Demo) flowOf(DemoData.resetPeaks(accountId, windowId))
            else repository(origin).history(accountId, windowId).map(ResetPeaks::usedAtResets)
        }

    /** The resets used and expired since [since]. The hub does not send its own yet. */
    fun resetEvents(since: Instant): Flow<List<ResetEvent>> = origin.flatMapLatest { origin ->
        when (origin) {
            Origin.Demo -> flowOf(DemoData.resetEvents(clock()).filter { it.at >= since })
            Origin.Own -> events.events(since)
            Origin.Hub -> flowOf(emptyList())
        }
    }

    private fun repository(origin: Origin): AccountsRepository =
        hub?.takeIf { origin == Origin.Hub } ?: own
}
