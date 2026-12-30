package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.TokenStore
import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.data.account.SignInManager
import dev.sebastiano.headroom.hub.accounts.AccountRecords
import dev.sebastiano.headroom.hub.accounts.AuthRemoteSignInSteps
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.ForgetfulMoveStore
import dev.sebastiano.headroom.hub.accounts.GatedAccounts
import dev.sebastiano.headroom.hub.accounts.HubAccounts
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.accounts.HubMoves
import dev.sebastiano.headroom.hub.accounts.HubOrOwnSettings
import dev.sebastiano.headroom.hub.accounts.HubOrOwnSignIn
import dev.sebastiano.headroom.hub.accounts.HubServiceSignIn
import dev.sebastiano.headroom.hub.accounts.HubSignIn
import dev.sebastiano.headroom.hub.accounts.MoveKeeper
import dev.sebastiano.headroom.hub.accounts.MoveStore
import dev.sebastiano.headroom.hub.accounts.MoverParts
import dev.sebastiano.headroom.hub.accounts.NoRecords
import dev.sebastiano.headroom.hub.accounts.RemoteSignInSteps
import dev.sebastiano.headroom.hub.client.NetworkHubConnector
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.NoResets
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.SettingsRepository
import dev.sebastiano.headroom.quota.QuotaFetchers
import dev.sebastiano.headroom.signin.DeviceSession
import dev.sebastiano.headroom.signin.RealSignInController
import dev.sebastiano.headroom.signin.SignInController
import dev.sebastiano.headroom.signin.SignInSteps
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.datetime.TimeZone
import kotlinx.io.IOException

/** What Headroom is built from. The iOS opener passes the real ones; tests pass fakes. */
internal class HeadroomParts(
    val repository: AccountsRepository,
    val tokenStore: TokenStore,
    val signInSteps: SignInSteps,
    val settings: SettingsRepository,
    val alerts: AlertPreferences,
    val resetEvents: ResetEventLog = ResetEventLog.None,
    val resetProvider: ResetProvider = NoResets,
    val quotaFetchers: QuotaFetchers? = null,
    val remoteSignInSteps: RemoteSignInSteps = AuthRemoteSignInSteps(),
    val startZCode: suspend () -> DeviceSession = { error("No ZCode sign-in here") },
    val startCursor: suspend () -> DeviceSession = { error("No Cursor sign-in here") },
    val clock: () -> Instant = Clock.System::now,
    val zone: () -> TimeZone = TimeZone::currentSystemDefault,
    /** Where the stats and history chart maths runs: off the main thread. */
    val compute: CoroutineDispatcher = Dispatchers.Default,
    /** All that a hub needs to go on with the accounts. */
    val records: AccountRecords = NoRecords,
    val moveStore: MoveStore = ForgetfulMoveStore(),
    val openHub: (CoroutineScope) -> HubLink = { scope ->
        HubLink(NetworkHubConnector(), ForgetfulHubMemory(), ForgetfulHubState(), scope)
    },
    /** What [openHub] gives to the [HubLink], so that the app can stop to follow the hub. */
    val follows: MutableStateFlow<Boolean> = MutableStateFlow(true),
    /** See [MoverParts]. */
    val onNewIds: suspend (Map<String, String>) -> Unit = {},
    val onClose: () -> Unit = {},
)

/**
 * Headroom for the iOS app: the accounts, sync, sign-in, settings, resets, stats and notifications,
 * wired as on Android. Everything the app observes arrives on [scope], which the iOS opener runs on
 * the main thread, so the callbacks can update SwiftUI state directly.
 *
 * While no account is signed in, the overview, the Stats and the Resets tabs show the demo
 * accounts, as the Android app does.
 */
public class Headroom
internal constructor(parts: HeadroomParts, private val scope: CoroutineScope) {
    private val clock = parts.clock
    /** Before all else: it says whether the app may use its own sign-ins. */
    private val moveKeeper = MoveKeeper(parts.moveStore)
    private val hubLink = parts.openHub(scope)
    private val settingsRepository = HubOrOwnSettings(parts.settings, hubLink.live)
    private val sources =
        Sources(
            GatedAccounts(parts.repository, moveKeeper),
            parts.resetEvents,
            clock,
            parts.zone,
            settingsRepository,
            HubAccounts(hubLink.live, scope),
            moveKeeper,
        )
    private val signInManager =
        SignInManager(parts.tokenStore, parts.repository, fetchers = parts.quotaFetchers)
    private val alertPreferences = parts.alerts
    private val onClose = parts.onClose
    private val delights = Delights(sources.accounts, clock(), scope)

    /** Adding an account, or signing one in again: on the hub while there is one. */
    public val signIn: HeadroomSignIn =
        HeadroomSignIn(
            HubOrOwnSignIn(
                HubSignIn(parts.remoteSignInSteps, scope, hubLink.live::signIn),
                RealSignInController(
                    steps = parts.signInSteps,
                    scope = scope,
                    completeAgain = { accountId, tokens ->
                        unlessMoving { signInManager.reauthenticate(accountId, tokens) }
                    },
                    complete = { tokens -> unlessMoving { signInManager.complete(tokens) } },
                ),
                scope,
                sources::signInPlace,
            ),
            scope,
        )

    /** Every provider, in the order the Android app lists them, with how each signs in. */
    public val providers: List<ProviderUi> = providersFor(parts.signInSteps)

    public val settings: HeadroomSettings = HeadroomSettings(settingsRepository, scope)

    public val accounts: HeadroomAccounts =
        HeadroomAccounts(sources, signInManager, parts.alerts, scope, clock, parts.compute)

    public val stats: HeadroomStats =
        HeadroomStats(sources, scope, clock, parts.zone, parts.compute)

    public val resets: HeadroomResets =
        HeadroomResets(
            sources = sources,
            overview = overview(),
            provider = parts.resetProvider,
            events = parts.resetEvents,
            scope = scope,
            clock = clock,
            startZCode = parts.startZCode,
            saveZCode = { accountId, tokens ->
                unlessMoving { signInManager.signInToZCode(accountId, tokens) }
                sources.refresh(accountId)
            },
            startCursor = parts.startCursor,
            saveCursor = { accountId, tokens ->
                unlessMoving { signInManager.signInToCursor(accountId, tokens) }
                sources.refresh(accountId)
            },
            onHub = { service ->
                HubServiceSignIn(
                    service,
                    { parts.remoteSignInSteps.isPageOf(service, it) },
                    scope,
                    // The hub reads them too, but does not say when it is done.
                    { sources.syncOnHub(it) },
                    hub = hubLink.live::signIn,
                )
            },
        )

    public val horizon: HeadroomHorizon = HeadroomHorizon(sources, scope, clock)

    /** The user's own hub. While there is one, it has the accounts, and this app shows them. */
    public val hub: HeadroomHub = HeadroomHub(hubLink, scope, moveKeeper, parts.follows)

    /** Gives the accounts of this app to the hub. */
    public val moves: HeadroomMoves =
        HeadroomMoves(
            HubMoves(
                moveKeeper,
                MoverParts(
                    parts.repository,
                    parts.records,
                    parts.alerts,
                    clock,
                    parts.compute,
                    parts.onNewIds,
                    signOut = signInManager::signOut,
                ),
                hubLink.live,
                scope,
            ),
            scope,
        )

    public val notifications: HeadroomNotifications =
        HeadroomNotifications(sources, settingsRepository, parts.alerts, clock, parts.zone)

    /** Calls [onChange] with the overview now and whenever it changes, until [Watch.cancel]. */
    public fun watchOverview(onChange: (OverviewUi) -> Unit): Watch =
        scope.watch(overview(), onChange)

    /**
     * Calls [onEvent] when a refresh brings new numbers or a weekly limit resets while the app is
     * open, until [Watch.cancel]. Each moment arrives once.
     */
    public fun watchDelights(onEvent: (DelightUi) -> Unit): Watch =
        scope.watch(delights.events, onEvent)

    /** Syncs [accountId], or every account when it is null. The overview shows the result. */
    public fun refresh(accountId: String?) {
        scope.launch { sources.refresh(accountId) }
    }

    /**
     * Syncs every account and returns when it is done, for a background refresh. Unlike [refresh],
     * it leaves the demo accounts alone, as the Android app's background refresh does. A hub syncs
     * by itself, so this only reads what it has, if the app does not follow it now.
     */
    public suspend fun refreshAll() {
        if (sources.isHub) hubLink.live.catchUp() else sources.real.refresh(accountId = null)
    }

    /** Stops everything this instance started. */
    public fun close() {
        signIn.cancel()
        scope.cancel()
        onClose()
    }

    /**
     * The real accounts, or the demo ones while there are none, with the settings and the alert
     * switches. It is worked out again every [TICK], so pace keeps moving between syncs.
     */
    private fun overview(): Flow<OverviewUi> =
        combine(
                delights.tracked,
                sources.origin,
                settingsRepository.settings,
                AlertStates.of(sources.accounts, alertPreferences),
                ticks(),
            ) { tracked, origin, settings, alerts, now ->
                UiMapping.overview(
                    tracked.accounts,
                    origin == Sources.Origin.Demo,
                    now,
                    settings,
                    alerts,
                    tracked.justReset,
                )
            }
            .distinctUntilChanged()

    /** A sign-in that was started before a move must not add or change an account during it. */
    private suspend fun <T> unlessMoving(signIn: suspend () -> T): T =
        moveKeeper.gate.pass({ throw IOException("The accounts are on their way to a hub") }) {
            signIn()
        }

    private fun ticks(): Flow<Instant> = flow {
        while (true) {
            emit(clock())
            delay(TICK)
        }
    }

    internal companion object {
        private val TICK: Duration = 1.minutes
    }
}

/**
 * Adding an account, or signing one in again: the same steps as on Android. The browser step is the
 * app's to show, in an `ASWebAuthenticationSession`, never in Safari, so the loopback listener
 * keeps running.
 */
public class HeadroomSignIn
internal constructor(private val controller: SignInController, private val scope: CoroutineScope) {
    /** Calls [onChange] with the step now and at every change, until [Watch.cancel]. */
    public fun watch(onChange: (SignInUi) -> Unit): Watch =
        scope.watch(controller.state.map(UiMapping::signIn).distinctUntilChanged(), onChange)

    /**
     * Starts signing in to the provider with [providerId]. With an [accountId], it signs that
     * account in again, keeping its history and name.
     */
    public fun start(providerId: String, accountId: String?) {
        val provider = Provider.fromId(providerId) ?: return
        controller.start(provider, accountId)
    }

    /** The code the provider's page showed, for when the browser could not return by itself. */
    public fun submitCode(code: String) {
        controller.submitCode(code)
    }

    public fun submitApiKey(key: String) {
        controller.submitApiKey(key)
    }

    /**
     * The answer at [SignInUi.SameAccount]: the account that it is, or null when it is another one.
     * When the user [isSure] of nothing, the hub uses no resets for the account.
     */
    public fun answerSameAccount(accountId: String?, isSure: Boolean) {
        controller.answerSameAccount(accountId, isSure)
    }

    public fun retry() {
        controller.retry()
    }

    public fun cancel() {
        controller.cancel()
    }
}

/** A running observation. [cancel] stops its callbacks. */
public class Watch internal constructor(private val job: Job) {
    public fun cancel() {
        job.cancel()
    }
}

internal fun <T> CoroutineScope.watch(flow: Flow<T>, onChange: (T) -> Unit): Watch =
    Watch(launch { flow.collect { onChange(it) } })
