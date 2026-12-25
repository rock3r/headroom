package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.DemoData
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.WindowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class HorizonMappingTest {
    private val now = Instant.parse("2026-12-24T12:00:00Z")
    private val accounts = DemoData.accounts(now)

    @Test
    fun `the events are every reset of the week with the soonest first`() {
        val events = HorizonMapping.horizon(accounts, now).events

        assertEquals(
            listOf(
                "demo-claude" to listOf("Session"),
                "demo-codex" to listOf("Session"),
                "demo-grok" to listOf("Weekly credits"),
                "demo-claude" to listOf("Weekly · all models", "Weekly · Opus"),
                "demo-copilot" to listOf("Monthly · premium requests"),
                "demo-codex" to listOf("Weekly"),
            ),
            events.map { it.accountId to it.windowLabels },
        )
        assertEquals(listOf(true, true, false, false, false, false), events.map { it.sessionOnly })
    }

    @Test
    fun `resets past the end of the rail and those of a stale account are left out`() {
        val stale = accounts.map {
            if (it.account.id == "demo-grok") it.copy(lastError = QuotaErrorKind.Auth) else it
        }

        val later = HorizonMapping.horizon(stale, now - 4.days)

        assertFalse(later.events.any { it.accountId == "demo-grok" })
        assertTrue(later.events.none { it.atEpochSeconds > later.endEpochSeconds })
    }

    @Test
    fun `at every event the limits it names are empty`() {
        val weekly = window("weekly", WindowKind.Weekly, 2.days + 940.milliseconds, 7.days)
        val session = window("session", WindowKind.Session, 2.days - 6.minutes, 5.hours)
        val state = account(weekly, session)

        val event = HorizonMapping.horizon(listOf(state), now).events.single()
        val at = Instant.fromEpochSeconds(event.atEpochSeconds)
        val projection = HorizonMapping.project(listOf(state), now, at)

        assertEquals(listOf("weekly", "session"), event.windowLabels)
        assertTrue(projection.windows.all { it.lastResetEpochSeconds != null })
        assertTrue(projection.windows.all { it.usedPercent < 0.1 })
    }

    @Test
    fun `a daily limit resets every day of the week`() {
        val state = account(window("daily", WindowKind.Daily, 5.hours, 1.days))

        val events = HorizonMapping.horizon(listOf(state), now).events

        assertEquals(
            (0..6).map { (now + 5.hours + it.days).epochSeconds },
            events.map { it.atEpochSeconds },
        )
        val dayThree = HorizonMapping.project(listOf(state), now, now + 2.days + 6.hours)
        assertEquals(
            (now + 5.hours + 2.days).epochSeconds,
            dayThree.windows.single().lastResetEpochSeconds,
        )
    }

    @Test
    fun `a session that is the main limit is an event of its own`() {
        val state = account(window("session", WindowKind.Session, 3.hours, 5.hours))

        assertFalse(HorizonMapping.horizon(listOf(state), now).events.single().sessionOnly)
    }

    @Test
    fun `the headline is the first account to run out and offers the roomiest one`() {
        val outlook = HorizonMapping.horizon(accounts, now).outlook

        assertEquals("runningOut", outlook.kind)
        assertEquals("demo-claude", outlook.accountId)
        assertEquals("Claude", outlook.accountTitle)
        assertEquals("demo-codex", outlook.roomiestAccountId)
        assertEquals(66.0, outlook.roomiestLeftPercent)
        assertEquals(88.0, outlook.tightestUsedPercent)
    }

    @Test
    fun `a projection past a reset empties that limit and leaves the others growing`() {
        val projection = HorizonMapping.project(accounts, now, now + 16.hours)

        val grok = projection.windows.single { it.accountId == "demo-grok" }
        val claude = projection.windows.single { it.windowId == "seven_day" }
        assertNotNull(grok.lastResetEpochSeconds)
        assertTrue(grok.usedPercent < 1.0)
        assertNull(claude.lastResetEpochSeconds)
        assertTrue(claude.usedPercent > 71.0)
    }

    @Test
    fun `a limit stays marked while it is over its pace and its reset clears the mark`() {
        fun marked(at: Duration) =
            HorizonMapping.project(accounts, now, now + at)
                .windows
                .filter { it.needsAttention }
                .map { it.accountId }
                .toSet()

        assertEquals(setOf("demo-claude", "demo-grok"), marked(1.hours))
        assertEquals(setOf("demo-claude"), marked(16.hours))
    }

    @Test
    fun `only a limit that runs out before its reset is in trouble`() {
        val windows = HorizonMapping.horizon(accounts, now).windows

        assertEquals(
            listOf("demo-claude" to "seven_day"),
            windows.filter { it.isInTrouble }.map { it.accountId to it.windowId },
        )
        val claude = windows.single { it.windowId == "seven_day" }
        assertEquals(
            HorizonMapping.horizon(accounts, now).outlook.atEpochSeconds,
            claude.runsOutAtEpochSeconds,
        )
        // It is nearly used up, but its reset comes first.
        assertTrue(windows.single { it.accountId == "demo-grok" }.needsAttention)
    }

    @Test
    fun `a limit that is out is in trouble until it resets`() {
        val state = account(window("weekly", WindowKind.Weekly, 2.days, 7.days, used = 100.0))
        val stale = state.copy(lastError = QuotaErrorKind.Auth)

        val out = HorizonMapping.horizon(listOf(state), now).windows.single()
        val back = HorizonMapping.project(listOf(state), now, now + 2.days).windows.single()

        assertTrue(out.isInTrouble)
        assertNull(out.runsOutAtEpochSeconds)
        assertFalse(back.isInTrouble)
        assertFalse(HorizonMapping.horizon(listOf(stale), now).windows.single().isInTrouble)
    }

    @Test
    fun `a spent allowance is in trouble only when the others do not make up for it`() {
        fun troubled(total: Double, second: Double) =
            HorizonMapping.horizon(listOf(jetBrains(total, first = 100.0, second)), now)
                .windows
                .filter { it.isInTrouble }
                .map { it.windowId }

        assertEquals(emptyList(), troubled(total = 33.4, second = 0.1))
        assertEquals(listOf("combined", "pro", "alumni"), troubled(total = 100.0, second = 100.0))
    }

    @Test
    fun `an outage lasts from the moment a limit runs out until it resets`() {
        val horizon = HorizonMapping.horizon(accounts, now)

        val outage = horizon.outages.single()
        assertEquals("demo-claude", outage.accountId)
        assertEquals(horizon.outlook.atEpochSeconds, outage.fromEpochSeconds)
        val reset = horizon.events.first { it.accountId == "demo-claude" && !it.sessionOnly }
        assertEquals(reset.atEpochSeconds, outage.untilEpochSeconds)
    }

    @Test
    fun `a daily limit that runs out does so every day`() {
        val state = account(window("daily", WindowKind.Daily, 12.hours, 1.days, used = 80.0))

        val outages = HorizonMapping.horizon(listOf(state), now).outages

        assertEquals((now + 3.hours).epochSeconds, outages[0].fromEpochSeconds)
        assertEquals((now + 12.hours + 15.hours).epochSeconds, outages[1].fromEpochSeconds)
        assertEquals((now + 36.hours).epochSeconds, outages[1].untilEpochSeconds)
        outages.forEach {
            val middle = Instant.fromEpochSeconds(it.fromEpochSeconds + 60)
            assertEquals(
                "limitReached",
                HorizonMapping.project(listOf(state), now, middle).outlook.kind,
            )
        }
    }

    @Test
    fun `a projection never goes back before now`() {
        val projection = HorizonMapping.project(accounts, now, now - 5.minutes)

        assertEquals(now.epochSeconds, projection.atEpochSeconds)
        assertEquals(71.0, projection.windows.single { it.windowId == "seven_day" }.usedPercent)
    }

    private fun window(
        id: String,
        kind: WindowKind,
        resetsIn: Duration,
        length: Duration,
        used: Double = 40.0,
    ) = QuotaWindow(id, id, kind, used, now + resetsIn, length)

    /** Two allowances, led by one that adds them up. */
    private fun jetBrains(total: Double, first: Double, second: Double): AccountState {
        fun monthly(id: String, used: Double) =
            window(id, WindowKind.Monthly, 8.days, 30.days, used)
                .copy(isSecondary = id != "combined")
        val windows =
            listOf(monthly("combined", total), monthly("pro", first), monthly("alumni", second))
        return AccountState(
            Account("a", Provider.JetBrains, "sam@example.com"),
            QuotaSnapshot(Provider.JetBrains, "a", null, windows, now),
        )
    }

    private fun account(vararg windows: QuotaWindow) =
        AccountState(
            Account("a", Provider.Claude, "sam@example.com"),
            QuotaSnapshot(Provider.Claude, "a", null, windows.toList(), now),
        )
}
