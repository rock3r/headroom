package dev.sebastiano.headroom.hub.server

import java.time.Instant
import java.time.InstantSource
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.toJavaDuration
import kotlin.time.toKotlinDuration

/**
 * Makes an address wait longer after each wrong password. The others do not wait, so nobody can
 * keep the owner out from another device.
 */
internal class SignInDelays(private val clock: InstantSource) {
    private class Wrong(val count: Int, val until: Instant)

    private val wrong = LinkedHashMap<String, Wrong>()

    val size: Int
        @Synchronized get() = wrong.size

    /** How long this address must still wait, or null when it can try now. */
    @Synchronized
    fun wait(address: String): Duration? {
        val until = wrong[address]?.until ?: return null
        val left = java.time.Duration.between(clock.instant(), until).toKotlinDuration()
        return left.takeIf { it.isPositive() }
    }

    @Synchronized
    fun wrong(address: String) {
        // Taken out first, so the address that failed last is also the last one in the map.
        val count = (wrong.remove(address)?.count ?: 0) + 1
        val steps = (count - FREE).coerceIn(0, MAX_STEPS)
        val delay = if (steps == 0) Duration.ZERO else (1 shl steps).seconds
        val until = clock.instant() + minOf(delay, longest).toJavaDuration()
        wrong[address] = Wrong(count, until)
        if (wrong.size > MAX_ADDRESSES) wrong.remove(wrong.keys.first())
    }

    @Synchronized
    fun right(address: String) {
        wrong.remove(address)
    }

    private companion object {
        /** Wrong passwords that cost nothing. */
        const val FREE = 4
        const val MAX_STEPS = 10
        const val MAX_ADDRESSES = 1_000
        val longest = 15.minutes
    }
}
