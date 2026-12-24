package dev.sebastiano.headroom.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant

/**
 * Where usage is heading if it goes on at the average rate so far, for looking ahead: the same
 * straight line as [Pace.projectedLimitAt] and [chartSummary], carried on past the reset. It is an
 * estimate, and the UI must say so.
 */
public object Forecast {
    /** Below this share of a window's length, its average rate is noise. */
    internal const val MIN_ELAPSED_FRACTION: Double = 0.05

    /** The [accounts] as they would be at [at]. One whose sign-in expired stays as it is. */
    public fun at(accounts: List<AccountState>, now: Instant, at: Instant): List<AccountState> =
        accounts.map { state ->
            val snapshot = state.snapshot
            if (snapshot == null || state.isSignInExpired) {
                state
            } else {
                state.copy(
                    snapshot = snapshot.copy(windows = snapshot.windows.map { at(it, now, at) }),
                )
            }
        }

    /**
     * The [window] as it would be at [at]. It is empty at each reset and fills again at the same
     * rate. A session only starts with the next request, so it stays empty after its reset, as does
     * a window of unknown length. Credits, unknown and unlimited windows never move.
     */
    public fun at(window: QuotaWindow, now: Instant, at: Instant): QuotaWindow {
        val resetsAt = window.resetsAt
        return when {
            at <= now || resetsAt == null || window.isInformational || window.isUnlimited -> window
            at < resetsAt ->
                window.usedAt(window.usedPercent + ratePerMilli(window, now) * (at - now))
            else -> window.afterReset(resetsAt, now, at)
        }
    }

    /**
     * When the [window] resets between [now] and [until]. A limit shorter than that resets more
     * than once, but for a session only the next reset is known.
     */
    public fun resets(window: QuotaWindow, now: Instant, until: Instant): List<Instant> {
        val next = window.resetsAt?.takeIf { it > now && it <= until }
        if (next == null || window.isInformational || window.isUnlimited) return emptyList()
        val length = window.period ?: return listOf(next)
        return generateSequence(next) { it + length }.takeWhile { it <= until }.toList()
    }

    /** True once enough of the [window] has gone by for its average rate to mean something. */
    internal fun hasRate(window: QuotaWindow, now: Instant): Boolean =
        (Pace.expectedPercent(window, now) ?: 0.0) >= MIN_ELAPSED_FRACTION * MAX_PERCENT

    /** When a [window] that is empty at [reset] is full again, or null without a rate. */
    internal fun fullAt(window: QuotaWindow, now: Instant, reset: Instant): Instant? {
        val rate = ratePerMilli(window, now)
        if (rate <= 0.0 || window.period == null) return null
        return reset + (MAX_PERCENT / rate).toLong().milliseconds
    }

    private fun QuotaWindow.afterReset(resetsAt: Instant, now: Instant, at: Instant): QuotaWindow {
        val length = period ?: return usedAt(0.0).copy(resetsAt = null)
        val sinceReset = at - resetsAt
        val periods = sinceReset.inWholeMilliseconds / length.inWholeMilliseconds
        val start = resetsAt + length * periods.toInt()
        return usedAt(ratePerMilli(this, now) * (at - start)).copy(resetsAt = start + length)
    }

    /** The time from one reset to the next, when that is known. */
    private val QuotaWindow.period: Duration?
        get() = length?.takeIf { it > Duration.ZERO && kind.repeats }

    /** Sessions start with a request; the longer windows follow one another without a gap. */
    private val WindowKind.repeats: Boolean
        get() = this != WindowKind.Session && this != WindowKind.Other

    /** Percentage points a millisecond, or 0 without a rate to go by. */
    private fun ratePerMilli(window: QuotaWindow, now: Instant): Double {
        val resetsAt = window.resetsAt ?: return 0.0
        val length = window.length ?: return 0.0
        if (!hasRate(window, now)) return 0.0
        val elapsed = (now - (resetsAt - length)).inWholeMilliseconds
        return if (elapsed > 0) window.usedPercent / elapsed else 0.0
    }

    private operator fun Double.times(duration: Duration): Double =
        this * duration.inWholeMilliseconds

    /** The window with [percent] used. The amounts and the parts keep their proportions. */
    private fun QuotaWindow.usedAt(percent: Double): QuotaWindow {
        // A provider can report more than the limit: that is not usage the forecast takes back.
        val used = percent.coerceIn(0.0, maxOf(MAX_PERCENT, usedPercent))
        val scale = if (usedPercent > 0.0) used / usedPercent else 0.0
        return copy(
            usedPercent = used,
            usedAmount = usedAmount?.times(scale),
            parts = parts.map { it.copy(usedPercent = it.usedPercent * scale) },
        )
    }
}
