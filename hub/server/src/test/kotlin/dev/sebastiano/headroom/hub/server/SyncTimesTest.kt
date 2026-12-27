package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.QuotaErrorKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class SyncTimesTest {
    private val period = 15.minutes

    @Test
    fun `an account is synced again after the period`() {
        assertEquals(START + period, SyncTimes.next(state(), null, period))
    }

    @Test
    fun `a new account is synced at once`() {
        val next = SyncTimes.next(state(fetchedAt = null), null, period)
        assertTrue(next != null && next < START)
    }

    @Test
    fun `nothing happens by itself when only the user asks`() {
        val state = state(resetsAt = START + 5.minutes)
        assertNull(SyncTimes.next(state, failed(1), period = null))
    }

    @Test
    fun `an account that is syncing has no next time`() {
        val running = SyncAttempt(START, isRunning = true, failures = 1)
        assertNull(SyncTimes.next(state(), running, period))
    }

    @Test
    fun `a reset is followed by a sync 15 seconds later`() {
        val reset = START + 5.minutes
        assertEquals(reset + 15.seconds, SyncTimes.next(state(resetsAt = reset), null, period))
    }

    @Test
    fun `a reset that a sync has already followed is not followed again`() {
        // The provider still reports the old time.
        val state = state(fetchedAt = START + 5.minutes + 15.seconds, resetsAt = START + 5.minutes)
        assertEquals(START + 20.minutes + 15.seconds, SyncTimes.next(state, null, period))
    }

    @Test
    fun `a limit that always ends soon does not keep the hub busy`() {
        val state = state(resetsAt = START + 5.seconds)
        assertEquals(START + 1.minutes, SyncTimes.next(state, null, period))
    }

    @Test
    fun `an old reset time means nothing without a sign-in`() {
        val state = state(resetsAt = START + 5.minutes, lastError = QuotaErrorKind.Auth)
        assertEquals(START + period, SyncTimes.next(state, null, period))
    }

    @Test
    fun `a failed sync is tried again after 90 seconds and only once`() {
        val old = state(fetchedAt = START - 60.minutes, lastError = QuotaErrorKind.Network)
        assertEquals(START + 90.seconds, SyncTimes.next(old, failed(1), period))
        assertEquals(START + period, SyncTimes.next(old, failed(2), period))
    }

    private fun failed(times: Int) = SyncAttempt(START, isRunning = false, failures = times)
}
