package dev.sebastiano.headroom.hub.server

import java.security.MessageDigest
import java.time.InstantSource
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

/**
 * Proves that the person at the browser can read the hub's log. It has only 40 bits, because the
 * user may have to type it. [DashboardAccess] makes an address wait after wrong ones.
 */
internal class LogCode(private val clock: InstantSource) {
    private val code = randomText(CODE_LENGTH, ALPHABET)
    private val end = clock.instant() + lifetime.toJavaDuration()

    val text: String = code.chunked(GROUP).joinToString("-")

    val isOver: Boolean
        get() = clock.instant() >= end

    fun matches(typed: String): Boolean {
        val plain = typed.uppercase().filter { it.isLetterOrDigit() }.map(::lookAlike)
        // Takes the same time for each wrong code.
        val same =
            MessageDigest.isEqual(
                plain.joinToString("").encodeToByteArray(),
                code.encodeToByteArray(),
            )
        return same && !isOver
    }

    private fun lookAlike(char: Char): Char =
        when (char) {
            'O' -> '0'
            'I',
            'L' -> '1'
            else -> char
        }

    companion object {
        val lifetime = 30.minutes

        /** Crockford's Base32. It has no letter that looks like a digit, and no U. */
        private const val ALPHABET = "0123456789ABCDEFGHJKMNPQRSTVWXYZ"
        private const val CODE_LENGTH = 8
        private const val GROUP = 4
    }
}
