package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.AccountState
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

/**
 * What the hub remembers of the last time it asked for an account's numbers.
 *
 * @property failures how many times in a row it got none.
 */
internal data class SyncAttempt(val at: Instant, val isRunning: Boolean, val failures: Int)

/** Decides when to ask a provider for new numbers. */
internal object SyncTimes {
    /** Providers need a moment after a reset before they report it. */
    val RESET_DELAY: Duration = 15.seconds

    /** An account that got no numbers is tried again after this, once. */
    val RETRY_DELAY: Duration = 90.seconds

    /** Some limits always end soon. They must not keep the hub busy. */
    val MIN_PAUSE: Duration = 1.minutes

    /**
     * When to sync the [state] next, or null when only the user asks for it, or when it is syncing
     * now. The time may have passed already.
     */
    fun next(state: AccountState, attempt: SyncAttempt?, period: Duration?): Instant? {
        if (period == null || attempt?.isRunning == true) return null
        // A failed sync counts here too, or it would be repeated without a pause.
        val last =
            listOfNotNull(state.snapshot?.fetchedAt, attempt?.at).maxOrNull()
                ?: return Instant.DISTANT_PAST
        val retry = (last + RETRY_DELAY).takeIf { attempt?.failures == 1 }
        return listOfNotNull(last + period, afterReset(state, last), retry).min()
    }

    /** After the first reset that the last sync cannot have seen. */
    private fun afterReset(state: AccountState, last: Instant): Instant? {
        // Without a sign-in nobody can say what a reset did.
        if (state.isSignInExpired) return null
        return state.snapshot
            ?.windows
            .orEmpty()
            .filterNot { it.isInformational }
            .mapNotNull { window -> window.resetsAt?.plus(RESET_DELAY) }
            .filter { it > last }
            .minOrNull()
            ?.let { maxOf(it, last + MIN_PAUSE) }
    }
}
