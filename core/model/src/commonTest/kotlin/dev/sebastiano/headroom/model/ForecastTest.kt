package dev.sebastiano.headroom.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertSame
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class ForecastTest {
    private val now = Instant.parse("2026-12-24T12:00:00Z")

    @Test
    fun `usage grows at the average rate so far`() {
        // Two days into the week and 20% used is 10% a day.
        val window = weekly(used = 20.0, resetsIn = 5.days)

        assertEquals(40.0, Forecast.at(window, now, now + 2.days).usedPercent, TOLERANCE)
    }

    @Test
    fun `now is the window as it is`() {
        val window = weekly(used = 20.0, resetsIn = 5.days)

        assertSame(window, Forecast.at(window, now, now))
        assertSame(window, Forecast.at(window, now, now - 1.hours))
    }

    @Test
    fun `usage stops at the limit`() {
        val window = weekly(used = 80.0, resetsIn = 5.days)

        assertEquals(100.0, Forecast.at(window, now, now + 4.days).usedPercent, TOLERANCE)
    }

    @Test
    fun `a window is empty at its reset and moves to the next one`() {
        val window = weekly(used = 80.0, resetsIn = 5.days)

        val after = Forecast.at(window, now, now + 5.days)

        assertEquals(0.0, after.usedPercent, TOLERANCE)
        assertEquals(now + 12.days, after.resetsAt)
    }

    @Test
    fun `usage grows again from zero after the reset`() {
        val window = weekly(used = 20.0, resetsIn = 5.days)

        assertEquals(10.0, Forecast.at(window, now, now + 6.days).usedPercent, TOLERANCE)
    }

    @Test
    fun `a session stays empty once it reset because nobody knows when the next one starts`() {
        val window = session(used = 60.0, resetsIn = 1.hours)

        val after = Forecast.at(window, now, now + 2.days)

        assertEquals(0.0, after.usedPercent, TOLERANCE)
        assertNull(after.resetsAt)
    }

    @Test
    fun `a window that just started keeps its usage because its rate means nothing yet`() {
        val window = weekly(used = 3.0, resetsIn = 7.days - 20.minutes)

        assertEquals(3.0, Forecast.at(window, now, now + 1.days).usedPercent, TOLERANCE)
    }

    @Test
    fun `a window of unknown length keeps its usage until it resets`() {
        val window = weekly(used = 30.0, resetsIn = 2.days, length = null)

        assertEquals(30.0, Forecast.at(window, now, now + 1.days).usedPercent, TOLERANCE)
        val after = Forecast.at(window, now, now + 3.days)
        assertEquals(0.0, after.usedPercent, TOLERANCE)
        assertNull(after.resetsAt)
    }

    @Test
    fun `credits and unlimited windows and windows without a reset never move`() {
        val credit = weekly(used = 30.0, resetsIn = 2.days).copy(kind = WindowKind.Credit)
        val unlimited = weekly(used = 30.0, resetsIn = 2.days).copy(isUnlimited = true)
        val idle = weekly(used = 30.0, resetsIn = 2.days).copy(resetsAt = null)

        for (window in listOf(credit, unlimited, idle)) {
            assertSame(window, Forecast.at(window, now, now + 3.days))
        }
    }

    @Test
    fun `a limit shorter than the look ahead starts over at each of its resets`() {
        // 12 hours in and 30% used is 60% a day.
        val window =
            weekly(used = 30.0, resetsIn = 12.hours, length = 1.days).copy(kind = WindowKind.Daily)

        val dayThree = Forecast.at(window, now, now + 2.days + 18.hours)

        assertEquals(15.0, dayThree.usedPercent, TOLERANCE)
        assertEquals(now + 3.days + 12.hours, dayThree.resetsAt)
        assertEquals(
            listOf(now + 12.hours, now + 36.hours),
            Forecast.resets(window, now, now + 2.days),
        )
    }

    @Test
    fun `a session has one known reset and one that passed has none`() {
        val open = session(used = 60.0, resetsIn = 1.hours)
        val passed = weekly(used = 60.0, resetsIn = (-1).hours)

        assertEquals(listOf(now + 1.hours), Forecast.resets(open, now, now + 7.days))
        assertEquals(emptyList(), Forecast.resets(passed, now, now + 7.days))
    }

    @Test
    fun `amounts and shares follow the percentage`() {
        val window =
            weekly(used = 20.0, resetsIn = 5.days)
                .copy(
                    usedAmount = 40.0,
                    limitAmount = 200.0,
                    parts = listOf(WindowPart("a", "A", 20.0, 0)),
                )

        val later = Forecast.at(window, now, now + 2.days)

        assertEquals(80.0, checkNotNull(later.usedAmount), TOLERANCE)
        assertEquals(40.0, later.parts.single().usedPercent, TOLERANCE)
    }

    @Test
    fun `an account whose sign-in expired is left as it is`() {
        val stale = account(weekly(20.0, 5.days)).copy(lastError = QuotaErrorKind.Auth)
        val live = account(weekly(20.0, 5.days))

        val later = Forecast.at(listOf(stale, live), now, now + 2.days)

        assertSame(stale, later.first())
        assertEquals(40.0, checkNotNull(later.last().primaryWindow).usedPercent, TOLERANCE)
    }

    private fun weekly(used: Double, resetsIn: Duration, length: Duration? = 7.days) =
        QuotaWindow("weekly", "Weekly", WindowKind.Weekly, used, now + resetsIn, length)

    private fun session(used: Double, resetsIn: Duration) =
        QuotaWindow("session", "Session", WindowKind.Session, used, now + resetsIn, 5.hours)

    private fun account(vararg windows: QuotaWindow) =
        AccountState(
            Account("a", Provider.Claude, "sam@example.com"),
            QuotaSnapshot(Provider.Claude, "a", null, windows.toList(), now),
        )

    private companion object {
        const val TOLERANCE = 0.001
    }
}
