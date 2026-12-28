package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTarget
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ResetTicketsTest {
    private val now = START + 5.minutes
    private val tomorrow = START + 1.days

    @Test
    fun `without a date and a number only a new list that worked shows that a reset is gone`() {
        val used = attempt(expiresAt = null, before = null)
        assertFalse(used.isGoneFrom(null, now))
        assertFalse(used.isGoneFrom(list(1, at = START), now))
        assertFalse(used.isGoneFrom(list(1).copy(resetsReadFailed = true), now))
        assertTrue(used.isGoneFrom(list(1), now))
    }

    @Test
    fun `a new reset does not hide that the used one is gone`() {
        val used = attempt(expiresAt = tomorrow, before = 1)
        assertFalse(used.isGoneFrom(list(1, tomorrow + 20.seconds), now))
        assertTrue(used.isGoneFrom(list(1, START + 9.days), now))
        assertTrue(used.isGoneFrom(list(1, tomorrow), tomorrow))
    }

    @Test
    fun `only the reset that the user saw is the next one`() {
        val seen = pool(2, tomorrow, START + 9.days)
        fun isNext(expiresAt: Instant?, before: Int?) =
            ResetTarget("r", expiresAt, before).isNextOf(seen)
        assertTrue(isNext(tomorrow + 20.seconds, 2))
        assertTrue(isNext(tomorrow, 3))
        assertFalse(isNext(tomorrow, 1))
        assertFalse(isNext(START + 9.days, 2))
        assertFalse(isNext(null, 2))
        assertEquals(true, ResetTarget("r", null, 2).isNextOf(pool(2)))
    }

    private fun attempt(expiresAt: Instant?, before: Int?) =
        ResetAttemptEntity(
            attemptKey = "k",
            accountId = ACCOUNT,
            provider = "codex",
            poolId = POOL,
            poolLabel = "Reset",
            ticket = "t",
            at = START.toEpochMilliseconds(),
            changedAt = START.toEpochMilliseconds(),
            state = LiveAttemptState.Used,
            targetId = "r",
            expiresAt = expiresAt?.toEpochMilliseconds(),
            availableBefore = before,
        )

    private fun pool(available: Int, vararg expiries: Instant) =
        ResetPool(POOL, "Reset", available, ResetScope.Unknown, expiries.toList())

    private fun list(available: Int, vararg expiries: Instant, at: Instant = now) =
        snapshot(at).copy(resets = ResetAvailability(listOf(pool(available, *expiries))))
}
