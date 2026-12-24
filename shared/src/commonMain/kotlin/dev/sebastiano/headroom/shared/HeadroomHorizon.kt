package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.Forecast
import dev.sebastiano.headroom.model.Outlook
import dev.sebastiano.headroom.model.Pace
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.WindowKind
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow

/** The accounts in one sentence, as [Outlook]. The app owns the words. */
public data class OutlookUi(
    /**
     * `unknown`, `clear`, `limitReached`, `runningOut`, `tight` or `signInNeeded`. All but the
     * first two are about the account in [accountId].
     */
    val kind: String,
    val accountId: String?,
    val accountTitle: String?,
    /** When the limit is back, or runs out. */
    val atEpochSeconds: Long?,
    /** The account with the most left, when there is more than one to choose from. */
    val roomiestAccountId: String?,
    val roomiestAccountTitle: String?,
    val roomiestLeftPercent: Double?,
    /** The most used of the limits that the sentence is about, or null when none is known. */
    val tightestUsedPercent: Double?,
)

/** A reset to come, for the time rail: every limit of an account that resets at that moment. */
public data class RailEventUi(
    val accountId: String,
    val accountTitle: String,
    val providerId: String,
    val atEpochSeconds: Long,
    /** The limits that reset then, the account's main one first. */
    val windowLabels: List<String>,
    /** Only a session resets then, and the account has another main limit. */
    val sessionOnly: Boolean,
)

/** What is coming: the sentence for now, and the resets of the next [HeadroomHorizon.SPAN]. */
public data class HorizonUi(
    val nowEpochSeconds: Long,
    val endEpochSeconds: Long,
    val outlook: OutlookUi,
    /** Soonest first. */
    val events: List<RailEventUi>,
    /** Every limit as it is now, with where it is heading. */
    val windows: List<ProjectedWindowUi>,
    /** The times an account is out, or will be at this rate, soonest first. */
    val outages: List<OutageUi>,
)

/** A time that an account cannot be used. */
public data class OutageUi(
    val accountId: String,
    val accountTitle: String,
    val fromEpochSeconds: Long,
    /** When the limit is back, or null when the provider does not say. */
    val untilEpochSeconds: Long?,
)

public data class ProjectedWindowUi(
    val accountId: String,
    val windowId: String,
    val usedPercent: Double,
    /** The limit's last reset between now and then, or null when there is none. */
    val lastResetEpochSeconds: Long?,
    /** Over its pace or nearly used up at that moment, by the same rule as [WindowUi]. */
    val needsAttention: Boolean,
    /**
     * Used up, or on its way to run out before its reset. Never one of several allowances while
     * they have room together.
     */
    val isInTrouble: Boolean,
    /** When it runs out at that rate, or null when it lasts until its reset, or is out already. */
    val runsOutAtEpochSeconds: Long?,
    /** Where usage would be at even pace at that moment, in percent, or null without a pace. */
    val expectedPercent: Double?,
    /** The next reset after that moment, when it is known. */
    val nextResetEpochSeconds: Long?,
)

/** The accounts at a moment to come, if usage goes on at the average rate so far. */
public data class ProjectionUi(
    val atEpochSeconds: Long,
    val outlook: OutlookUi,
    val windows: List<ProjectedWindowUi>,
)

/** Looks ahead: which resets are coming, and where usage is heading. */
public class HeadroomHorizon
internal constructor(
    private val sources: Sources,
    private val scope: CoroutineScope,
    private val clock: () -> Instant,
) {
    private var latest: List<AccountState> = emptyList()

    /** Calls [onChange] with the horizon now and as it changes, until [Watch.cancel]. */
    public fun watch(onChange: (HorizonUi) -> Unit): Watch =
        scope.watch(
            combine(sources.accounts, ticks()) { accounts, _ ->
                    latest = accounts
                    HorizonMapping.horizon(accounts, clock())
                }
                .distinctUntilChanged(),
            onChange,
        )

    /**
     * The accounts of the last horizon [watch] delivered, as they would be at [atEpochSeconds]. It
     * is quick enough to call for every step of a drag.
     */
    public fun project(atEpochSeconds: Long): ProjectionUi =
        HorizonMapping.project(latest, clock(), Instant.fromEpochSeconds(atEpochSeconds))

    private fun ticks() = flow {
        while (true) {
            emit(Unit)
            delay(TICK)
        }
    }

    internal companion object {
        /** How far the rail looks ahead. */
        val SPAN: Duration = 7.days
        private val TICK: Duration = 1.minutes
    }
}

/**
 * Whether the account has separate allowances, and the one that leads them is not [isShort]. A
 * spent one then stops nothing, as the work goes on with the next.
 */
internal fun AccountState.allowancesMakeUpForEachOther(isShort: (QuotaWindow) -> Boolean): Boolean =
    account.provider.windowsAreSeparateAllowances && primaryWindow?.let { !isShort(it) } == true

internal object HorizonMapping {
    /** Limits of one account this close together reset as one event. */
    private val TOGETHER = 10.minutes
    private const val FULL = 100.0

    fun horizon(accounts: List<AccountState>, now: Instant): HorizonUi =
        HorizonUi(
            nowEpochSeconds = now.epochSeconds,
            endEpochSeconds = (now + HeadroomHorizon.SPAN).epochSeconds,
            outlook = outlook(Outlook.of(accounts, now)),
            events = events(accounts, now),
            windows = windows(accounts, accounts, now, now),
            outages =
                Outlook.outages(accounts, now, now + HeadroomHorizon.SPAN).map {
                    OutageUi(
                        accountId = it.account.id,
                        accountTitle = it.account.name,
                        fromEpochSeconds = it.from.epochSeconds,
                        untilEpochSeconds = it.until?.epochSeconds,
                    )
                },
        )

    fun project(accounts: List<AccountState>, now: Instant, at: Instant): ProjectionUi {
        val then = maxOf(now, at)
        val projected = Forecast.at(accounts, now, then)
        return ProjectionUi(
            atEpochSeconds = then.epochSeconds,
            outlook = outlook(Outlook.of(projected, then)),
            windows = windows(accounts, projected, now, then),
        )
    }

    /** The limits of the [projected] accounts, which are the [accounts] as they are [then]. */
    private fun windows(
        accounts: List<AccountState>,
        projected: List<AccountState>,
        now: Instant,
        then: Instant,
    ): List<ProjectedWindowUi> =
        accounts.zip(projected).flatMap { (before, after) ->
            val isLive = !before.isSignInExpired
            val canBeInTrouble =
                isLive && !after.allowancesMakeUpForEachOther { Outlook.isInTrouble(it, then) }
            val canNeedAttention =
                isLive && !after.allowancesMakeUpForEachOther { Pace.needsAttention(it, then) }
            before.windows().zip(after.windows()) { was, will ->
                ProjectedWindowUi(
                    accountId = before.account.id,
                    windowId = will.id,
                    usedPercent = will.usedPercent,
                    lastResetEpochSeconds =
                        Forecast.resets(was, now, then).lastOrNull()?.epochSeconds,
                    needsAttention = canNeedAttention && Pace.needsAttention(will, then),
                    isInTrouble = canBeInTrouble && Outlook.isInTrouble(will, then),
                    runsOutAtEpochSeconds =
                        Outlook.runsOutAt(will, then)
                            .takeIf { isLive && will.usedPercent < FULL }
                            ?.epochSeconds,
                    expectedPercent = Pace.expectedPercent(will, then),
                    nextResetEpochSeconds = will.resetsAt?.epochSeconds,
                )
            }
        }

    fun outlook(outlook: Outlook): OutlookUi {
        val headline = outlook.headline
        val (kind, account, at) = parts(headline)
        return OutlookUi(
            kind = kind,
            accountId = account?.id,
            accountTitle = account?.name,
            atEpochSeconds = at?.epochSeconds,
            roomiestAccountId = outlook.roomiest?.account?.id,
            roomiestAccountTitle = outlook.roomiest?.account?.name,
            roomiestLeftPercent = outlook.roomiest?.leftPercent,
            tightestUsedPercent = outlook.tightestUsedPercent,
        )
    }

    private fun parts(headline: Outlook.Headline): Triple<String, Account?, Instant?> =
        when (headline) {
            Outlook.Headline.Unknown -> Triple("unknown", null, null)
            Outlook.Headline.Clear -> Triple("clear", null, null)
            is Outlook.Headline.LimitReached ->
                Triple("limitReached", headline.account, headline.until)
            is Outlook.Headline.RunningOut -> Triple("runningOut", headline.account, headline.at)
            is Outlook.Headline.Tight -> Triple("tight", headline.account, headline.until)
            is Outlook.Headline.SignInNeeded -> Triple("signInNeeded", headline.account, null)
        }

    /** The resets up to the end of the rail. A stale account's times are not to be trusted. */
    private fun events(accounts: List<AccountState>, now: Instant): List<RailEventUi> =
        accounts
            .filterNot { it.isSignInExpired }
            .flatMap { state ->
                val primary = state.primaryWindow
                state
                    .windows()
                    .flatMap { window ->
                        Forecast.resets(window, now, now + HeadroomHorizon.SPAN).map {
                            Reset(window, it)
                        }
                    }
                    .sortedWith(compareBy({ it.at }, { it.window.id != primary?.id }))
                    .grouped()
                    .map { event(state, it) }
            }
            .sortedBy { it.atEpochSeconds }

    private class Reset(val window: QuotaWindow, val at: Instant)

    /** Splits resets, sorted by time, where the gap to the group's first one is too long. */
    private fun List<Reset>.grouped(): List<List<Reset>> =
        fold(mutableListOf<MutableList<Reset>>()) { groups, reset ->
            val start = groups.lastOrNull()?.first()?.at
            if (start != null && reset.at - start <= TOGETHER) groups.last().add(reset)
            else groups.add(mutableListOf(reset))
            groups
        }

    /** The event is at the last of the [resets], when all of its limits are empty. */
    private fun event(state: AccountState, resets: List<Reset>): RailEventUi {
        val primary = state.primaryWindow
        val windows = resets.map { it.window }.distinctBy { it.id }
        val last = resets.last().at
        return RailEventUi(
            accountId = state.account.id,
            accountTitle = state.account.name,
            providerId = state.account.provider.id,
            atEpochSeconds = last.epochSeconds + if (last.nanosecondsOfSecond > 0) 1 else 0,
            windowLabels = windows.sortedBy { it.id != primary?.id }.map { it.label },
            sessionOnly = windows.all { it.kind == WindowKind.Session && it.id != primary?.id },
        )
    }

    private fun AccountState.windows(): List<QuotaWindow> = snapshot?.windows.orEmpty()
}
