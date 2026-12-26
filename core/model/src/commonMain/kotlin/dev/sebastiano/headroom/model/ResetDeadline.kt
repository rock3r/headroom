package dev.sebastiano.headroom.model

import kotlin.coroutines.AbstractCoroutineContextElement
import kotlin.coroutines.CoroutineContext
import kotlin.coroutines.coroutineContext
import kotlin.time.Instant

/**
 * The last moment at which a reset may be sent. Reading the status and renewing a sign-in come
 * first and can be slow, so every redeemer asks [isOver] again right before the request that uses
 * the reset. It also names the reset it is for, by [resetExpiresAt]: another one must not be used
 * in its place. Without a deadline in the coroutine context, as when the user redeems, it is never
 * over, and any reset may be used.
 */
public class ResetDeadline(
    private val at: Instant,
    private val resetExpiresAt: Instant? = null,
    private val now: () -> Instant,
) : AbstractCoroutineContextElement(ResetDeadline) {
    public companion object Key : CoroutineContext.Key<ResetDeadline> {
        public suspend fun isOver(): Boolean =
            coroutineContext[ResetDeadline]?.let { it.now() > it.at } == true

        /** When the only reset that may be used now expires, or null when any may be used. */
        public suspend fun onlyResetExpiringAt(): Instant? =
            coroutineContext[ResetDeadline]?.resetExpiresAt
    }
}
