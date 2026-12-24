package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.reset.ResetAlarmPlanner
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.ResetPolicy
import dev.sebastiano.headroom.model.ResetReminderPolicy
import dev.sebastiano.headroom.model.ResetUsePolicy
import dev.sebastiano.headroom.model.SettingsRepository
import dev.sebastiano.headroom.model.SignInAlertPolicy
import dev.sebastiano.headroom.model.WindowKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.datetime.TimeZone
import kotlinx.datetime.toLocalDateTime

/**
 * The local notifications the iOS app should have scheduled now. iOS cannot wake an app at an exact
 * moment to check that a limit really reset, as Android's alarms do, so the alerts fire at the
 * reset time the provider announced.
 */
public data class NotificationPlanUi(
    /** One per window that can alert, has its alert on, and resets later. */
    val resetAlerts: List<ResetAlertUi>,
    /** At most one per day, for the usable resets that expire within a day of it. */
    val reminders: List<ReminderUi>,
    /** Accounts whose sign-in just expired: warn about them now. */
    val signInAlerts: List<SignInAlertUi>,
    /** Account ids whose sign-in warning must go: they synced fine again, or were removed. */
    val signInCancels: List<String>,
    /** The keys of the sign-in warnings that are out: pass them to the next plan. */
    val signInNotified: List<String>,
    /** The expiring resets a reminder covers now, or already did: pass them to the next plan. */
    val reminded: List<String>,
)

public data class ResetAlertUi(
    /** Stable per account and window, so a new plan replaces the old notification. */
    val id: String,
    val accountId: String,
    val windowId: String,
    /** The account, with its label when the user has several of the same provider. */
    val accountName: String,
    val monthly: Boolean,
    val fireAtEpochSeconds: Long,
    /** When the window resets after this one, for "Next reset …". */
    val nextResetAtEpochSeconds: Long?,
    /** A session that ran out, which only [HeadroomNotifications.planByAccount] has alerts for. */
    val session: Boolean = false,
)

public data class ReminderUi(
    /** Stable per day. */
    val id: String,
    val fireAtEpochSeconds: Long,
    val resets: List<ReminderItemUi>,
    /** The reset keys to record only after iOS accepts this notification. */
    val resetKeys: List<String>,
)

public data class ReminderItemUi(
    val accountName: String,
    val expiresAtEpochSeconds: Long,
    /** The account to open on a tap, at its resets. */
    val accountId: String,
)

public data class SignInAlertUi(
    val accountId: String,
    val providerName: String,
    /** The account's label when the user has several of the same provider. */
    val label: String?,
    val syncedAtEpochSeconds: Long?,
    /** True when the account signs in with an API key rather than OAuth. */
    val usesApiKey: Boolean = false,
    /** Why an auth sync failed, such as `keyExpired`, or null for a generic auth failure. */
    val authReason: String? = null,
) {
    public constructor(
        accountId: String,
        providerName: String,
        label: String?,
        syncedAtEpochSeconds: Long?,
    ) : this(accountId, providerName, label, syncedAtEpochSeconds, false, null)
}

/** The accounts that ran out of a limit and hold a reset for it. */
public data class ResetOffersUi(
    /** The offers to make now. */
    val post: List<ResetOfferUi>,
    /** The ids of offers that no longer hold: take them back. */
    val cancel: List<String>,
    /** The ids of the offers that are out: pass them to the next call. */
    val offered: List<String>,
)

public data class ResetOfferUi(
    val id: String,
    val accountId: String,
    /** The account, with its label when the user has several of the same provider. */
    val accountName: String,
    /** The pool whose reset helps. */
    /** The limits that ran out and that the reset gives back. */
    val limits: List<String>,
    /** The limits that stay used up after the reset. */
    val stillOut: List<String>,
    /** When the [limits] are back without a reset, when the provider says. */
    val backAtEpochSeconds: Long?,
)

/** Plans the reset alerts, the reset expiry reminders and the sign-in warnings. */
public class HeadroomNotifications
internal constructor(
    private val sources: Sources,
    private val settings: SettingsRepository,
    private val alerts: AlertPreferences,
    private val clock: () -> Instant,
    private val zone: () -> TimeZone,
) {
    /**
     * The notifications to have scheduled now, for the real accounts. [signInNotified] and
     * [reminded] are what the last plan returned, so a warning or a reminder goes out once.
     */
    public suspend fun plan(
        signInNotified: List<String>,
        reminded: List<String>,
    ): NotificationPlanUi {
        val accounts = sources.real.current()
        return plan(accounts, alertStates(accounts), signInNotified, reminded)
    }

    /**
     * The same as [plan], for an app with one alert switch per account, as the Mac app has. The
     * switch is for all of the account's weekly and monthly limits, and for a session that ran out.
     * Limits that reset together make one alert.
     */
    public suspend fun planByAccount(
        signInNotified: List<String>,
        reminded: List<String>,
    ): NotificationPlanUi {
        val accounts = sources.real.current()
        val alertStates = alertStates(accounts)
        return plan(accounts, alertStates, signInNotified, reminded)
            .copy(resetAlerts = NotificationPlanner.accountAlerts(accounts, alertStates, clock()))
    }

    private suspend fun alertStates(accounts: List<AccountState>): AlertStates =
        AlertStates.of(flowOf(accounts), alerts).first()

    private suspend fun plan(
        accounts: List<AccountState>,
        alertStates: AlertStates,
        signInNotified: List<String>,
        reminded: List<String>,
    ): NotificationPlanUi =
        NotificationPlanner.plan(
            accounts = accounts,
            settings = settings.settings.first(),
            alerts = alertStates,
            now = clock(),
            zone = zone(),
            signInNotified = signInNotified.toSet(),
            reminded = reminded.toSet(),
        )

    /**
     * The resets to offer now, for the real accounts. [offered] is what the last call returned, so
     * the user gets one offer each time a limit runs out.
     */
    public suspend fun resetOffers(offered: List<String>): ResetOffersUi =
        NotificationPlanner.resetOffers(sources.real.current(), clock(), offered)
}

internal object NotificationPlanner {
    fun resetOffers(
        accounts: List<AccountState>,
        now: Instant,
        offered: List<String>,
    ): ResetOffersUi {
        val offers =
            ResetUsePolicy.offers(accounts, now).map { offer ->
                ResetOfferUi(
                    id = OFFER_ID + offer.key,
                    accountId = offer.account.id,
                    accountName =
                        accounts.first { it.account.id == offer.account.id }.displayName(accounts),
                    limits = offer.restored.map { it.label },
                    stillOut = offer.stillOut.map { it.label },
                    backAtEpochSeconds = offer.backAt?.epochSeconds,
                )
            }
        val ids = offers.map { it.id }
        val (kept, over) =
            offered.partition {
                it in ids || ResetUsePolicy.isStillOut(it.removePrefix(OFFER_ID), accounts, now)
            }
        return ResetOffersUi(offers.filter { it.id !in offered }, over, (kept + ids).distinct())
    }

    private const val OFFER_ID = "offer:"

    /** A reminder that is already due goes out a few seconds from now. */
    private val DUE_DELAY = 5.seconds

    /** Limits of one account this close together reset as one. */
    private val TOGETHER = 10.minutes
    private const val FULL = 100.0

    fun plan(
        accounts: List<AccountState>,
        settings: AppSettings,
        alerts: AlertStates,
        now: Instant,
        zone: TimeZone,
        signInNotified: Set<String>,
        reminded: Set<String>,
    ): NotificationPlanUi {
        val signIn = SignInAlertPolicy.decide(accounts, signInNotified)
        val reminders = reminders(accounts, settings, now, zone, reminded)
        return NotificationPlanUi(
            resetAlerts = resetAlerts(accounts, alerts, now),
            reminders = reminders.map { it.ui },
            signInAlerts =
                signIn.post.map { state ->
                    SignInAlertUi(
                        accountId = state.account.id,
                        providerName = state.account.provider.displayName,
                        label = state.account.label.takeIf { accounts.hasSeveral(state) },
                        syncedAtEpochSeconds = state.snapshot?.fetchedAt?.epochSeconds,
                        usesApiKey = state.account.provider.usesApiKey,
                        authReason = state.authReason?.id(),
                    )
                },
            signInCancels = signIn.cancel.toList(),
            signInNotified = signIn.notified.toList(),
            reminded = reminded(reminded, reminders.flatMap { it.keys }.toSet(), now),
        )
    }

    /**
     * The resets handed to the system, for the next plan: the ones planned now, and the ones whose
     * reminder has gone out. A pending reminder left out of this plan, because the user turned
     * reminders off, is forgotten, so it is planned again if they turn them back on. Resets that
     * expired are forgotten too: they can never be due again.
     */
    private fun reminded(before: Set<String>, planned: Set<String>, now: Instant): List<String> =
        (before + planned).filter { key ->
            val expiresAt = expiryOf(key) ?: return@filter false
            expiresAt > now && (key in planned || expiresAt - ResetReminderPolicy.LEAD <= now)
        }

    /** When the reset with this reminder [key] expires. */
    private fun expiryOf(key: String): Instant? =
        key.substringAfterLast('/').toLongOrNull()?.let(Instant::fromEpochMilliseconds)

    private fun resetAlerts(
        accounts: List<AccountState>,
        alerts: AlertStates,
        now: Instant,
    ): List<ResetAlertUi> =
        ResetAlarmPlanner.plan(accounts, now) { accountId, window ->
                alerts.isOn(accountId, window)
            }
            .mapNotNull { alarm ->
                val state =
                    accounts.firstOrNull { it.account.id == alarm.accountId }
                        ?: return@mapNotNull null
                val window =
                    state.snapshot?.windows?.firstOrNull { it.id == alarm.windowId }
                        ?: return@mapNotNull null
                ResetAlertUi(
                    id = "reset:${alarm.accountId}/${alarm.windowId}",
                    accountId = alarm.accountId,
                    windowId = alarm.windowId,
                    accountName = state.displayName(accounts),
                    monthly = window.kind == WindowKind.Monthly,
                    fireAtEpochSeconds = alarm.triggerAt.epochSeconds,
                    nextResetAtEpochSeconds =
                        window.length?.let { (alarm.expectedResetAt + it).epochSeconds },
                )
            }

    /** The alerts of the accounts with any alert on, one for each time that something resets. */
    fun accountAlerts(
        accounts: List<AccountState>,
        alerts: AlertStates,
        now: Instant,
    ): List<ResetAlertUi> =
        accounts
            .filterNot { it.isSignInExpired }
            .flatMap { state ->
                val windows = state.snapshot?.windows.orEmpty()
                if (windows.none { alerts.isOn(state.account.id, it) }) emptyList()
                else
                    windows
                        .filter { ResetPolicy.canAlert(it) || isSpentSession(it) }
                        .mapNotNull { window -> window.resetsAt?.let { window to it } }
                        .filter { (_, at) -> at + ResetPolicy.CHECK_DELAY > now }
                        .sortedBy { (_, at) -> at }
                        .together()
                        .map { accountAlert(state, it, accounts) }
            }

    private fun isSpentSession(window: QuotaWindow): Boolean =
        window.kind == WindowKind.Session && !window.isUnlimited && window.usedPercent >= FULL

    /** Splits resets, sorted by time, where the gap to the group's first one is too long. */
    private fun List<Pair<QuotaWindow, Instant>>.together():
        List<List<Pair<QuotaWindow, Instant>>> =
        fold(emptyList()) { groups, reset ->
            val group = groups.lastOrNull()
            if (group != null && reset.second - group.first().second <= TOGETHER) {
                groups.dropLast(1) + listOf(group + reset)
            } else {
                groups + listOf(listOf(reset))
            }
        }

    /** One alert, once the last of the [resets] is done. It names the longest limit. */
    private fun accountAlert(
        state: AccountState,
        resets: List<Pair<QuotaWindow, Instant>>,
        accounts: List<AccountState>,
    ): ResetAlertUi {
        val (window, _) =
            resets.firstOrNull { (window, _) -> window.id == state.primaryWindow?.id }
                ?: resets.maxBy { (window, _) -> window.length ?: Duration.ZERO }
        val at = resets.last().second
        return ResetAlertUi(
            id = "reset:${state.account.id}/${window.id}",
            accountId = state.account.id,
            windowId = window.id,
            accountName = state.displayName(accounts),
            monthly = window.kind == WindowKind.Monthly,
            fireAtEpochSeconds = (at + ResetPolicy.CHECK_DELAY).epochSeconds,
            // A session only starts again with the next request.
            nextResetAtEpochSeconds =
                window.length
                    ?.takeIf { window.kind != WindowKind.Session }
                    ?.let { (at + it).epochSeconds },
            session = window.kind == WindowKind.Session,
        )
    }

    /**
     * The usable resets that expire, one reminder a day before each, grouped by the local day the
     * reminder falls on: at most one notification a day, as on Android. A reminder already due goes
     * out at once, unless an earlier plan covered its reset. One an earlier plan scheduled for
     * later is planned again, as the scheduler cancels what a plan leaves out.
     */
    private fun reminders(
        accounts: List<AccountState>,
        settings: AppSettings,
        now: Instant,
        zone: TimeZone,
        reminded: Set<String>,
    ): List<PlannedReminder> =
        ResetReminderPolicy.expiringResets(accounts, settings, now)
            .filter { it.key !in reminded || it.expiresAt - ResetReminderPolicy.LEAD > now }
            .map { reset ->
                reset to maxOf(reset.expiresAt - ResetReminderPolicy.LEAD, now + DUE_DELAY)
            }
            .groupBy { (_, at) -> at.toLocalDateTime(zone).date }
            .map { (day, resets) ->
                PlannedReminder(
                    ui =
                        ReminderUi(
                            id = "reminder:$day",
                            fireAtEpochSeconds = resets.minOf { (_, at) -> at }.epochSeconds,
                            resetKeys = resets.map { (reset, _) -> reset.key },
                            resets =
                                resets.map { (reset, _) ->
                                    val state = accounts.first { it.account.id == reset.account.id }
                                    ReminderItemUi(
                                        state.displayName(accounts),
                                        reset.expiresAt.epochSeconds,
                                        reset.account.id,
                                    )
                                },
                        ),
                    keys = resets.map { (reset, _) -> reset.key },
                )
            }
            .sortedBy { it.ui.fireAtEpochSeconds }
}

/** A reminder, with the keys of the expiring resets it covers. */
internal class PlannedReminder(val ui: ReminderUi, val keys: List<String>)

/** "Claude", or "Claude · sam@example.com" when the user has several Claude accounts. */
internal fun AccountState.displayName(accounts: List<AccountState>): String =
    if (accounts.hasSeveral(this)) "${account.name} · ${account.label}" else account.name

private fun List<AccountState>.hasSeveral(state: AccountState): Boolean =
    count { it.account.provider == state.account.provider } > 1
