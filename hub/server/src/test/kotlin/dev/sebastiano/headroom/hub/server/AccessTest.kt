package dev.sebastiano.headroom.hub.server

import java.time.Instant
import java.time.InstantSource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds

class AccessTest {
    private val clock = FakeClock()

    @Test
    fun `a code from the log is short and different each time`() {
        val code = LogCode(clock)
        assertTrue(Regex("[0-9A-HJKMNP-TV-Z]{4}-[0-9A-HJKMNP-TV-Z]{4}").matches(code.text))
        assertNotEquals(code.text, LogCode(clock).text)
    }

    @Test
    fun `a code can be typed with spaces and small letters and letters that look like digits`() {
        val code = LogCode(clock)
        assertTrue(code.matches(code.text))
        assertTrue(code.matches(" " + code.text.replace("-", " ").lowercase()))
        assertTrue(code.matches(code.text.replace('0', 'o').replace('1', 'l')))
        assertFalse(code.matches(""))
        assertFalse(code.matches(code.text.dropLast(1)))
        assertFalse(code.matches(LogCode(clock).text))
    }

    @Test
    fun `a code ends after 30 minutes`() {
        val code = LogCode(clock)
        clock.pass(30.minutes - 1.seconds)
        assertTrue(code.matches(code.text))
        clock.pass(1.seconds)
        assertFalse(code.matches(code.text))
    }

    @Test
    fun `a password matches only itself and its hash is different each time`() {
        val hash = PasswordHash.of("correct horse")
        assertTrue(hash.matches("correct horse"))
        assertFalse(hash.matches("correct horsE"))
        assertNotEquals(hash.encoded, PasswordHash.of("correct horse").encoded)
        assertTrue(hash.encoded.startsWith("pbkdf2-sha256:600000:"))
        assertTrue(PasswordHash(hash.encoded).matches("correct horse"))
    }

    @Test
    fun `a password matches however the keyboard writes its accents`() {
        assertTrue(PasswordHash.of("caff\u00e8 e latte").matches("caffe\u0300 e latte"))
    }

    @Test
    fun `wrong passwords cause growing delays for that address only`() {
        val delays = SignInDelays(clock)
        repeat(4) { delays.wrong("a") }
        assertNull(delays.wait("a"))
        delays.wrong("a")
        assertEquals(2.seconds, delays.wait("a"))
        clock.pass(2.seconds)
        assertNull(delays.wait("a"))
        delays.wrong("a")
        assertEquals(4.seconds, delays.wait("a"))
        repeat(30) { delays.wrong("a") }
        assertEquals(15.minutes, delays.wait("a"))
        assertNull(delays.wait("b"))
        delays.right("a")
        assertNull(delays.wait("a"))
    }

    @Test
    fun `many addresses cannot fill the memory`() {
        val delays = SignInDelays(clock)
        repeat(5_000) { delays.wrong("address $it") }
        assertTrue(delays.size <= 1_000)
    }

    @Test
    fun `a session ends after 12 hours or at sign-out`() {
        val sessions = Sessions(clock)
        val first = sessions.start()
        val second = sessions.start()
        assertNotEquals(first, second)
        sessions.end(second)
        assertFalse(sessions.isOpen(second))
        clock.pass(12.hours - 1.seconds)
        assertTrue(sessions.isOpen(first))
        clock.pass(1.seconds)
        assertFalse(sessions.isOpen(first))
        assertFalse(sessions.isOpen("made up"))
        val last = sessions.start()
        sessions.endAll()
        assertFalse(sessions.isOpen(last))
    }
}

internal class FakeClock : InstantSource {
    private var now = Instant.parse("2027-01-01T00:00:00Z")

    override fun instant(): Instant = now

    fun pass(time: Duration) {
        now = now.plusMillis(time.inWholeMilliseconds)
    }
}
