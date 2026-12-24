package dev.sebastiano.headroom.model

import kotlin.time.Instant

/**
 * The accounts in one sentence: the most pressing thing to know now, and where there is room
 * instead. Only an account's main limit and its session count, as those stop all work on it; a full
 * limit for a single model does not.
 */
public data class Outlook(
    val headline: Headline,
    /** The account with the most left, to suggest when another is short. Null without a choice. */
    val roomiest: Room?,
    /** The most used of all the limits that count, or null when none is known. */
    val tightestUsedPercent: Double? = null,
) {
    public sealed interface Headline {
        /** No limits to talk about: nothing synced yet, or what is known is out of date. */
        public data object Unknown : Headline

        /** Every account has room. */
        public data object Clear : Headline

        /** The [account] cannot be used until [until], or until some unknown time. */
        public data class LimitReached(val account: Account, val until: Instant?) : Headline

        /** At the average rate so far, the [account] reaches a limit at [at], before its reset. */
        public data class RunningOut(val account: Account, val at: Instant) : Headline

        /** The [account] is nearly used up, but lasts until it resets at [until]. */
        public data class Tight(val account: Account, val until: Instant?) : Headline

        /** The [account]'s numbers are out of date until the user signs in again. */
        public data class SignInNeeded(val account: Account) : Headline
    }

    public data class Room(val account: Account, val leftPercent: Double)

    public companion object {
        public fun of(accounts: List<AccountState>, now: Instant): Outlook {
            val live = accounts.filterNot { it.isSignInExpired }.map { Limits(it, now) }
            return Outlook(
                headline = headline(accounts, live, now),
                roomiest = roomiest(live),
                tightestUsedPercent = live.flatMap { it.windows }.maxOfOrNull { it.usedPercent },
            )
        }

        private fun headline(
            accounts: List<AccountState>,
            live: List<Limits>,
            now: Instant,
        ): Headline =
            limitReached(live)
                ?: runningOut(live, now)
                ?: tight(live)
                ?: accounts
                    .firstOrNull { it.isSignInExpired }
                    ?.let { Headline.SignInNeeded(it.account) }
                ?: if (live.any { it.isKnown }) Headline.Clear else Headline.Unknown

        /** Of the accounts that are out, the one that is back first. */
        private fun limitReached(live: List<Limits>): Headline? =
            live
                .filter { it.full.isNotEmpty() }
                .map { limits ->
                    val resets = limits.full.map { it.resetsAt }
                    Headline.LimitReached(
                        limits.account,
                        if (null in resets) null else resets.filterNotNull().max(),
                    )
                }
                .minByOrNull { it.until ?: Instant.DISTANT_FUTURE }

        private fun runningOut(live: List<Limits>, now: Instant): Headline? =
            live
                .flatMap { limits ->
                    limits.windows
                        .filter { Forecast.hasRate(it, now) && Pace.needsAttention(it, now) }
                        .mapNotNull { window ->
                            Pace.projectedLimitAt(window, now)?.let {
                                Headline.RunningOut(limits.account, it)
                            }
                        }
                }
                .minByOrNull { it.at }

        private fun tight(live: List<Limits>): Headline? =
            live
                .flatMap { limits -> limits.windows.map { limits.account to it } }
                .filter { (_, window) -> window.usedPercent >= Pace.NEARLY_FULL_PERCENT }
                .maxByOrNull { (_, window) -> window.usedPercent }
                ?.let { (account, window) -> Headline.Tight(account, window.resetsAt) }

        private fun roomiest(live: List<Limits>): Room? {
            val known = live.filter { it.windows.isNotEmpty() }
            if (known.size < 2) return null
            return known
                .filter { it.full.isEmpty() }
                .map { limits ->
                    Room(limits.account, limits.windows.minOf { it.remainingPercent })
                }
                .maxByOrNull { it.leftPercent }
        }
    }

    /** The limits that stop all work on an account, leaving out any that has reset since. */
    private class Limits(state: AccountState, now: Instant) {
        val account: Account = state.account
        private val main: List<QuotaWindow> =
            listOfNotNull(state.primaryWindow, state.sessionWindow).distinctBy { it.id }
        private val current: List<QuotaWindow> = main.filterNot { window ->
            window.resetsAt?.let { it <= now } == true
        }
        /** Also true for an account that has no limit to reach. */
        val isKnown: Boolean =
            current.isNotEmpty() || main.isEmpty() && !state.snapshot?.windows.isNullOrEmpty()
        val windows: List<QuotaWindow> = current.filterNot { it.isUnlimited || it.isInformational }
        val full: List<QuotaWindow> = windows.filter { it.usedPercent >= MAX_PERCENT }
    }
}
