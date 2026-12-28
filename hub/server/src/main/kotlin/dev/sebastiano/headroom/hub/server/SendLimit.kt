package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAttemptAnswer
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetDeadline
import dev.sebastiano.headroom.model.ResetUsePolicy
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull

/**
 * The time in which the hub may use the reset that expires at [expiresAt] by itself. A request that
 * comes too late could use the next reset.
 *
 * @param isWanted is asked right before the reset is used, as the user may have turned this off.
 */
internal class SendLimit(
    private val expiresAt: Instant,
    private val clock: Clock,
    private val isWanted: () -> Boolean,
) {
    private val time = ProviderTime()
    private var now: (() -> Instant)? = null

    /** Runs the last [requests] before the reset is used. They show what time it is. */
    suspend fun <T> before(requests: suspend () -> T): T {
        val result = withContext(time) { requests() }
        now = time.clock(clock.now())
        return result
    }

    /** Why the reset must not be used now. Null when it can be. */
    fun refusal(): Refusal? =
        when {
            !isWanted() -> Refusal(answer = null)
            now == null -> Refusal(LiveAttemptAnswer.NoClock)
            left <= Duration.ZERO -> Refusal(LiveAttemptAnswer.TooLate)
            else -> null
        }

    /** @property answer is null when the user has turned this off. */
    class Refusal(val answer: LiveAttemptAnswer?)

    private val left: Duration
        get() = now?.let { deadline - it() } ?: Duration.ZERO

    /** Without an answer in time, nobody knows what the request did. */
    suspend fun send(request: suspend () -> RedeemOutcome): RedeemOutcome {
        val now = checkNotNull(now) { "The time is not known" }
        return withTimeoutOrNull(left) {
            withContext(ResetDeadline(deadline, expiresAt, now)) { request() }
        } ?: RedeemOutcome.Unconfirmed
    }

    private val deadline: Instant
        get() = expiresAt - ResetUsePolicy.MIN_LEFT_TO_SEND
}
