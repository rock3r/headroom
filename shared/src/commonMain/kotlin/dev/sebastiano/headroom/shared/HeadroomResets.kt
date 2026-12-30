package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.hub.accounts.HubOrOwnLinkedSignIn
import dev.sebastiano.headroom.hub.accounts.HubResets
import dev.sebastiano.headroom.hub.accounts.HubServiceSignIn
import dev.sebastiano.headroom.hub.accounts.LinkedServiceOnHub
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.HubResetProblem
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemIntent
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.RedeemSession
import dev.sebastiano.headroom.model.RedeemStep
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.ResetRefresh
import dev.sebastiano.headroom.model.ResetUsePolicy
import dev.sebastiano.headroom.signin.DeviceSession
import dev.sebastiano.headroom.signin.LinkedSignIn
import dev.sebastiano.headroom.signin.ServiceSignIn
import dev.sebastiano.headroom.signin.ServiceSignInState
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** The Resets tab. */
public data class ResetsTabUi(
    val isDemo: Boolean,
    /** Upcoming resets with their alert on, out of the [alertWindows] upcoming ones. */
    val alertsOn: Int,
    val alertWindows: Int,
    /**
     * Accounts holding resets the redeem sheet can offer, in the user's order. An expired sign-in's
     * resets are as old as its usage, so it is left out.
     */
    val withResets: List<AccountUi>,
    /**
     * Every window that can alert and resets later, soonest first, leaving out accounts whose
     * sign-in expired.
     */
    val upcoming: List<UpcomingResetUi>,
    /**
     * How much each window was used when it reset: every window that can alert, or an account's
     * main window when none can, in the user's order.
     */
    val history: List<ResetHistoryUi>,
)

public data class UpcomingResetUi(
    val accountId: String,
    val accountTitle: String,
    val providerId: String,
    val windowId: String,
    val windowLabel: String,
    val kind: String,
    val resetsAtEpochSeconds: Long,
    val alertOn: Boolean,
    /** The account's label when another account has the same name: "Claude (sam@work)". */
    val accountLabel: String?,
)

public data class ResetHistoryUi(
    val accountId: String,
    val accountTitle: String,
    val providerId: String,
    val windowLabel: String,
    /** Used at each past reset, oldest first. */
    val peaks: List<Double>,
    /** Used so far in the current window. */
    val current: Double,
    val windowId: String,
    /** The account's label when another account has the same name. */
    val accountLabel: String?,
)

/** One step of the redeem sheet, as [RedeemStep]. */
public sealed interface RedeemUi {
    public data object Idle : RedeemUi

    public data class ChoosePool(val pools: List<ResetPoolUi>) : RedeemUi

    /**
     * [keepsWeeklyDay] is true for Claude, whose weekly day does not move with a reset. With
     * [mayHaveUsedOne], the last attempt was never confirmed, so this could be a second reset. With
     * [usedAtEpochSeconds], a reset was used then that the provider still shows.
     */
    public data class Confirm(
        val pool: ResetPoolUi,
        val canGoBack: Boolean,
        val keepsWeeklyDay: Boolean,
        val mayHaveUsedOne: Boolean,
        val usedAtEpochSeconds: Long?,
    ) : RedeemUi

    public data class Resetting(val pool: ResetPoolUi) : RedeemUi

    public data class Checking(val pool: ResetPoolUi) : RedeemUi

    /**
     * [outcome] is `success`, `nothingToReset`, `noCredit`, `cooldown`, `ineligible`,
     * `unconfirmed`, `rateLimited`, `signInAgain`, `failed` or `unsupported`. With a hub, it can
     * also be `hubAway`, or `changed` when the resets are not those that the user saw. Nothing was
     * used then.
     */
    public data class Finished(
        val outcome: String,
        val resetsLeft: Int?,
        val retryAfterEpochSeconds: Long?,
        /** Nothing was used, or the same attempt can safely be sent again. */
        val canTryAgain: Boolean,
        /** Read the status of an attempt whose answer was lost, without sending it again. */
        val canCheckAgain: Boolean,
        /** Give up on an unconfirmed attempt, and go on to another reset. */
        val canUseAnother: Boolean,
    ) : RedeemUi

    public data object Asking : RedeemUi

    /** [answer] is `granted`, `notYet`, `throttled`, `signInAgain`, `failed` or `unsupported`. */
    public data class Answered(val answer: String, val retryAfterEpochSeconds: Long?) : RedeemUi

    /** The provider needs its own sign-in (ZCode, for Z.AI) before resets can be used. */
    public data object SignInRequired : RedeemUi
}

/** Where a second sign-in is, for the sheet that shows it. */
public sealed interface ServiceSignInUi {
    public data object Idle : ServiceSignInUi

    public data object Starting : ServiceSignInUi

    /** The sign-in page at [url] is open; [opened] grows each time the user asks for it again. */
    public data class Waiting(val url: String, val opened: Int) : ServiceSignInUi

    /** The hub has the sign-in, and the app waits for the numbers that it brings. */
    public data object Reading : ServiceSignInUi

    public data object Done : ServiceSignInUi

    /**
     * [error] is `denied`, `expired`, `network`, `differentAccount` or `unknown`. With a hub, it
     * can also be `hub`, `hubNetwork`, `unsafePage` or `notSaved`, as in [SignInUi.Failed], or
     * `notRead`: the hub has the sign-in, but sent no new numbers. To start again only reads them.
     */
    public data class Failed(
        val error: String,
        val otherAccount: String? = null,
        val expectedAccount: String? = null,
    ) : ServiceSignInUi {
        public constructor(error: String) : this(error, null, null)
    }
}

/** The Resets tab, the redeem sheet and the second sign-ins. */
@OptIn(ExperimentalCoroutinesApi::class)
public class HeadroomResets
internal constructor(
    private val sources: Sources,
    private val overview: Flow<OverviewUi>,
    provider: ResetProvider,
    events: ResetEventLog,
    private val scope: CoroutineScope,
    clock: () -> Instant = Clock.System::now,
    startZCode: suspend () -> DeviceSession,
    saveZCode: suspend (accountId: String, tokens: TokenSet) -> Unit,
    startCursor: suspend () -> DeviceSession,
    saveCursor: suspend (accountId: String, tokens: TokenSet) -> Unit,
    onHub: (LinkedServiceOnHub) -> HubServiceSignIn,
) {
    public val redeem: HeadroomRedeem = HeadroomRedeem(sources, provider, events, scope, clock)

    /** Uses resets by itself, right before they expire. */
    public val automatic: HeadroomAutoResets = HeadroomAutoResets(sources, redeem, scope, clock)

    public val zCode: HeadroomServiceSignIn =
        HeadroomServiceSignIn(
            HubOrOwnLinkedSignIn(
                onHub(LinkedServiceOnHub.ZCode),
                ServiceSignIn("ZCode", startZCode, saveZCode, scope),
                scope,
                sources::signInPlace,
            ),
            scope,
        )

    public val cursor: HeadroomServiceSignIn =
        HeadroomServiceSignIn(
            HubOrOwnLinkedSignIn(
                onHub(LinkedServiceOnHub.Cursor),
                ServiceSignIn("Cursor", startCursor, saveCursor, scope),
                scope,
                sources::signInPlace,
            ),
            scope,
        )

    /** Calls [onChange] with the Resets tab now and at every change, until [Watch.cancel]. */
    public fun watchTab(onChange: (ResetsTabUi) -> Unit): Watch = scope.watch(tab(), onChange)

    private fun tab(): Flow<ResetsTabUi> = overview.flatMapLatest { view ->
        val windows =
            view.accounts.flatMap { account ->
                ResetsMapping.historyWindows(account).map { account.id to it.id }
            }
        val peaks =
            if (windows.isEmpty()) flowOf(emptyMap())
            else
                combine(windows.map { (a, w) -> sources.resetPeaks(a, w) }) { all ->
                    windows.zip(all.toList()).toMap()
                }
        peaks.map { all ->
            ResetsMapping.tab(view) { accountId, windowId -> all[accountId to windowId].orEmpty() }
        }
    }
}

/**
 * The ZCode sign-in a Z.AI account's resets need, and the Cursor sign-in a Grok account's Cursor
 * windows need. A [ServiceSignIn] named "ZCode" or "Cursor", or one that the hub makes while there
 * is a hub.
 */
public class HeadroomServiceSignIn
internal constructor(private val signIn: LinkedSignIn, private val scope: CoroutineScope) {
    /** Calls [onChange] with the sign-in, until [Watch.cancel]. */
    public fun watch(onChange: (ServiceSignInUi) -> Unit): Watch =
        scope.watch(signIn.state.map(::ui).distinctUntilChanged(), onChange)

    /** Starts the sign-in of an account, or opens its page again. */
    public fun start(accountId: String) {
        signIn.start(accountId)
    }

    public fun cancel() {
        signIn.cancel()
    }

    private fun ui(state: ServiceSignInState): ServiceSignInUi =
        when (state) {
            ServiceSignInState.Idle -> ServiceSignInUi.Idle
            is ServiceSignInState.Starting -> ServiceSignInUi.Starting
            is ServiceSignInState.Waiting -> ServiceSignInUi.Waiting(state.url, state.opened)
            is ServiceSignInState.Reading -> ServiceSignInUi.Reading
            is ServiceSignInState.Done -> ServiceSignInUi.Done
            is ServiceSignInState.Failed ->
                ServiceSignInUi.Failed(
                    state.error.uiId(),
                    state.otherAccount,
                    state.expectedAccount,
                )
        }
}

/**
 * The redeem sheet. A redeem goes through the same [RedeemSession] as on Android, and each attempt
 * is saved before it is sent, so no path uses two resets by mistake. After a reset works, it is
 * written to the reset history, and the account syncs [ResetRefresh.DELAY] later, when the provider
 * has applied it.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class HeadroomRedeem
internal constructor(
    private val sources: Sources,
    provider: ResetProvider,
    events: ResetEventLog,
    private val scope: CoroutineScope,
    private val clock: () -> Instant = Clock.System::now,
) {
    private val session = MutableStateFlow<RedeemSession?>(null)
    private var pendingStart: Job? = null
    private var pools: (ResetPool) -> ResetPoolUi = {
        UiMapping.pool(Provider.Codex, emptyList(), it)
    }
    private var keepsWeeklyDay = false

    /** What the open sheet uses resets through while there is a hub. */
    private var hubResets: HubResets? = null
    internal val settling = SettlingResets(sources, provider, events, scope, clock)

    /** The account whose expiring reset [HeadroomAutoResets] is using now, if any. */
    internal val automatic = MutableStateFlow<String?>(null)

    /** True while the provider is working: the sheet must stay open, and no other can start. */
    public val isBusy: Boolean
        get() = session.value?.busy == true

    /** The account whose sheet is open, or was open last. */
    private var openAccountId: String? = null

    /** Calls [onChange] with the redeem step, until [Watch.cancel]. */
    public fun watch(onChange: (RedeemUi) -> Unit): Watch =
        scope.watch(
            session.flatMapLatest {
                it?.step?.map { step ->
                    ResetsMapping.step(step, keepsWeeklyDay, pools).with(hubResets?.problem)
                } ?: flowOf(RedeemUi.Idle)
            },
            onChange,
        )

    /**
     * Opens the sheet for an account: to use one of its resets, or, with [askForMore], to ask the
     * provider for another.
     */
    public fun start(accountId: String, askForMore: Boolean) {
        start(accountId, askForMore, poolId = null)
    }

    /**
     * Opens the sheet at the confirmation of the reset that a notification offered. The offer may
     * be old, so the account syncs first. False when it no longer holds, and nothing opens then.
     */
    public suspend fun startOffered(accountId: String): Boolean =
        withContext(scope.coroutineContext.minusKey(Job)) {
            val accounts = sources.syncedAccounts(accountId, clock) ?: return@withContext false
            val offer =
                ResetUsePolicy.offers(accounts, clock()).firstOrNull { it.account.id == accountId }
            if (offer == null || isBusy || automatic.value == accountId) {
                return@withContext false
            }
            start(accountId, askForMore = false, offer.pool.id)
            pendingStart?.join()
            session.value != null
        }

    private fun start(accountId: String, askForMore: Boolean, poolId: String?) {
        if (isBusy || automatic.value == accountId) return
        openAccountId = accountId
        pendingStart?.cancel()
        session.value = null
        pendingStart = scope.launch {
            val state =
                sources.resettable().firstOrNull { it.account.id == accountId } ?: return@launch
            currentCoroutineContext().ensureActive()
            val hub = sources.hubResets(accountId)
            // The hub takes a request only for the numbers that the user sees.
            val availability =
                (if (hub == null) state.snapshot?.resets else hub.availability(state.account))
                    ?: return@launch
            val windows = state.snapshot?.windows.orEmpty()
            pools = { UiMapping.pool(state.account.provider, windows, it) }
            keepsWeeklyDay = state.account.provider == Provider.Claude
            hubResets = hub
            val redeem =
                RedeemSession(
                    account = state.account,
                    availability = availability,
                    provider = hub ?: settling.of(state.account),
                    intent = if (askForMore) RedeemIntent.AskForMore else RedeemIntent.Use,
                )
            session.value = redeem
            redeem.start()
            poolId?.let(redeem::choose)
        }
    }

    /** The user has the account's sheet open, or the provider is working on another one's. */
    internal fun isInUse(accountId: String): Boolean =
        isBusy ||
            openAccountId == accountId && (session.value != null || pendingStart?.isActive == true)

    public fun choosePool(poolId: String) {
        session.value?.choose(poolId)
    }

    public fun back() {
        session.value?.back()
    }

    public fun confirm(): Unit = run { it.confirm() }

    /** After resets that have changed, the user sees the new ones and decides again. */
    public fun tryAgain() {
        val accountId = openAccountId
        if (hubResets?.problem == HubResetProblem.Changed && !isBusy && accountId != null) {
            start(accountId, askForMore = false)
        } else {
            run { it.tryAgain() }
        }
    }

    public fun checkAgain(): Unit = run { it.checkAgain() }

    /** Goes on to another reset, although the last attempt was never confirmed. */
    public fun useAnother(): Unit = run { it.useAnother() }

    public fun ask(): Unit = run { it.ask() }

    /** Uses the reset a granted ask gave. */
    public fun useNow(): Unit = run { it.useNow() }

    /** Closes the sheet. Nothing happens while the provider is working: see [isBusy]. */
    public fun close() {
        if (!isBusy) {
            pendingStart?.cancel()
            pendingStart = null
            session.value = null
        }
    }

    private fun run(action: suspend (RedeemSession) -> Unit) {
        val current = session.value ?: return
        scope.launch { if (session.value === current) action(current) }
    }
}

private fun RedeemUi.with(problem: HubResetProblem?): RedeemUi =
    if (problem != null && this is RedeemUi.Finished) copy(outcome = problem.id) else this

internal object ResetsMapping {
    fun step(
        step: RedeemStep,
        keepsWeeklyDay: Boolean,
        pools: (ResetPool) -> ResetPoolUi,
    ): RedeemUi =
        when (step) {
            is RedeemStep.ChoosePool -> RedeemUi.ChoosePool(step.pools.map(pools))
            is RedeemStep.Confirm ->
                RedeemUi.Confirm(
                    pools(step.pool),
                    step.canGoBack,
                    keepsWeeklyDay,
                    step.mayHaveUsedOne,
                    step.usedAt?.epochSeconds,
                )
            is RedeemStep.Resetting -> RedeemUi.Resetting(pools(step.pool))
            is RedeemStep.Checking -> RedeemUi.Checking(pools(step.pool))
            is RedeemStep.Finished -> finished(step)
            RedeemStep.Asking -> RedeemUi.Asking
            is RedeemStep.Answered -> answered(step.answer)
            RedeemStep.SignInRequired -> RedeemUi.SignInRequired
        }

    /**
     * The Resets tab, as the Android Resets screen picks its rows: [peaks] gives how much of a
     * window was used at each of its past resets.
     */
    fun tab(
        view: OverviewUi,
        peaks: (accountId: String, windowId: String) -> List<Double>,
    ): ResetsTabUi {
        val inYourOrder = yourOrder(view)
        val sharedNames =
            view.accounts.groupingBy { it.title }.eachCount().filterValues { it > 1 }.keys
        fun AccountUi.distinctLabel(): String? = label.takeIf {
            title in sharedNames && it != title
        }
        // A stale account's resets get no alert, so they are not listed as upcoming.
        val upcoming =
            view.accounts
                .filterNot { it.signInExpired }
                .flatMap { account ->
                    account.windows
                        .filter { window ->
                            window.canAlert &&
                                (window.resetsAtEpochSeconds ?: 0) > view.nowEpochSeconds
                        }
                        .map { account to it }
                }
                .sortedBy { (_, window) -> window.resetsAtEpochSeconds }
        return ResetsTabUi(
            isDemo = view.isDemo,
            alertsOn = upcoming.count { (_, window) -> window.alertOn },
            alertWindows = upcoming.size,
            withResets =
                inYourOrder.filter { account ->
                    !account.signInExpired && account.resets?.pools?.any { it.isOffered } == true
                },
            upcoming =
                upcoming.map { (account, window) ->
                    UpcomingResetUi(
                        account.id,
                        account.title,
                        account.providerId,
                        window.id,
                        window.label,
                        window.kind,
                        checkNotNull(window.resetsAtEpochSeconds),
                        window.alertOn,
                        account.distinctLabel(),
                    )
                },
            history =
                inYourOrder.flatMap { account ->
                    historyWindows(account).map { window ->
                        ResetHistoryUi(
                            account.id,
                            account.title,
                            account.providerId,
                            window.label,
                            peaks(account.id, window.id),
                            window.usedPercent,
                            window.id,
                            account.distinctLabel(),
                        )
                    }
                },
        )
    }

    /** Every window of [account] that can alert, or its main window when none can. */
    fun historyWindows(account: AccountUi): List<WindowUi> =
        account.windows.filter { it.canAlert }.ifEmpty { listOfNotNull(account.primary) }

    private fun yourOrder(view: OverviewUi): List<AccountUi> {
        val byId = view.accounts.associateBy { it.id }
        return view.yourOrder.mapNotNull { byId[it] }
    }

    fun finished(step: RedeemStep.Finished): RedeemUi.Finished {
        val outcome = step.outcome
        return RedeemUi.Finished(
            outcome = outcomeId(outcome),
            resetsLeft = (outcome as? RedeemOutcome.Success)?.resetsLeft,
            retryAfterEpochSeconds =
                (outcome as? RedeemOutcome.RateLimited)?.retryAfter?.epochSeconds,
            canTryAgain = step.canTryAgain,
            canCheckAgain = step.canCheckAgain,
            canUseAnother = step.canUseAnother,
        )
    }

    fun answered(answer: AskOutcome): RedeemUi.Answered =
        RedeemUi.Answered(
            answer =
                when (answer) {
                    is AskOutcome.Granted -> "granted"
                    is AskOutcome.NotYet -> "notYet"
                    AskOutcome.Throttled -> "throttled"
                    is AskOutcome.Failed ->
                        if (answer.kind == QuotaErrorKind.Auth) "signInAgain" else "failed"
                    AskOutcome.Unsupported -> "unsupported"
                },
            retryAfterEpochSeconds = (answer as? AskOutcome.NotYet)?.retryAfter?.epochSeconds,
        )

    fun outcomeId(outcome: RedeemOutcome): String =
        when (outcome) {
            is RedeemOutcome.Success -> "success"
            RedeemOutcome.NothingToReset -> "nothingToReset"
            RedeemOutcome.NoCredit -> "noCredit"
            RedeemOutcome.Cooldown -> "cooldown"
            RedeemOutcome.Ineligible -> "ineligible"
            RedeemOutcome.Unconfirmed -> "unconfirmed"
            is RedeemOutcome.RateLimited -> "rateLimited"
            RedeemOutcome.SignInAgain -> "signInAgain"
            is RedeemOutcome.Failed -> "failed"
            RedeemOutcome.Unsupported -> "unsupported"
        }
}
