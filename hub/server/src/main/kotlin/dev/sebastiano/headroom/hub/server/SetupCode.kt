package dev.sebastiano.headroom.hub.server

import java.security.MessageDigest
import java.time.InstantSource
import kotlin.time.Duration.Companion.minutes
import kotlin.time.toJavaDuration

/** Proves that the person at the first setup can read the hub's log. */
internal class SetupCode(private val clock: InstantSource) {
    private val code = randomBytes(CODE_BYTES).toHexString()
    private val end = clock.instant() + lifetime.toJavaDuration()

    /** In groups, because the user may have to type it. */
    val text: String = code.chunked(GROUP).joinToString("-")

    fun matches(typed: String): Boolean {
        val plain = typed.filter { it.isLetterOrDigit() }.lowercase()
        // Takes the same time for each wrong code.
        val same = MessageDigest.isEqual(plain.encodeToByteArray(), code.encodeToByteArray())
        return same && clock.instant() < end
    }

    companion object {
        val lifetime = 30.minutes
        private const val CODE_BYTES = 16
        private const val GROUP = 4
    }
}
