package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.AuthFailureReason
import dev.sebastiano.headroom.model.DemoData
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.WindowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Instant
import kotlinx.datetime.TimeZone

class NotificationPlannerTest {
    private val now = Instant.parse("2026-09-27T12:32:00Z")
    private val accounts = DemoData.accounts(now)

    private fun plan(
        accounts: List<AccountState> = this.accounts,
        settings: AppSettings = AppSettings(),
        signInNotified: Set<String> = emptySet(),
        reminded: Set<String> = emptySet(),
        now: Instant = this.now,
    ) =
        NotificationPlanner.plan(
            accounts,
            settings,
            AlertStates.Defaults,
            now,
            TimeZone.UTC,
            signInNotified,
            reminded,
        )

    @Test
    fun `weekly windows alert at their reset and monthly ones stay off by default`() {
        val alerts = plan().resetAlerts

        assertTrue(alerts.isNotEmpty())
        assertTrue(alerts.none { it.monthly }, "Copilot's monthly window is off by default")
        val grok = alerts.first { it.accountId == "demo-grok" }
        val window = accounts.first { it.account.id == "demo-grok" }.snapshot!!.windows.first()
        assertEquals(window.resetsAt!!.epochSeconds + 10, grok.fireAtEpochSeconds)
        assertEquals((window.resetsAt!! + 7.days).epochSeconds, grok.nextResetAtEpochSeconds)
        assertEquals("reset:demo-grok/weekly", grok.id)
    }

    private fun accountAlerts(accounts: List<AccountState>) =
        NotificationPlanner.accountAlerts(accounts, AlertStates.Defaults, now)

    private fun claude(sessionUsed: Double = 24.0): AccountState {
        val state = accounts.first { it.account.id == "demo-claude" }
        val windows =
            state.snapshot!!.windows.map {
                if (it.kind == WindowKind.Session) it.copy(usedPercent = sessionUsed) else it
            }
        return state.copy(snapshot = state.snapshot!!.copy(windows = windows))
    }

    @Test
    fun `an account's limits that reset together make one alert`() {
        val alert = accountAlerts(listOf(claude())).single()

        val weekly = claude().snapshot!!.windows.filter { it.kind == WindowKind.Weekly }
        assertEquals(2, weekly.size)
        assertEquals("demo-claude", alert.accountId)
        assertEquals(weekly.maxOf { it.resetsAt!! }.epochSeconds + 10, alert.fireAtEpochSeconds)
    }

    @Test
    fun `a session makes an alert only once it ran out`() {
        assertTrue(accountAlerts(listOf(claude(99.0))).none { it.windowId == "five_hour" })

        val alerts = accountAlerts(listOf(claude(100.0)))

        assertEquals(listOf("five_hour", "seven_day"), alerts.map { it.windowId })
        assertEquals(listOf(true, false), alerts.map { it.session })
        assertNull(alerts.first().nextResetAtEpochSeconds)
    }

    @Test
    fun `an account without any alert on or with an old sign-in makes none`() {
        val copilot = accounts.filter { it.account.id == "demo-copilot" }
        val expired = claude(100.0).copy(lastError = QuotaErrorKind.Auth)

        assertTrue(accountAlerts(copilot + expired).isEmpty())
    }

    @Test
    fun `an expired sign-in is warned about once and cleared when it syncs again`() {
        val expired = DemoData.accountsWithExpiredSignIn(now)

        val first = plan(accounts = expired)
        assertEquals(listOf("demo-claude"), first.signInAlerts.map { it.accountId })
        assertTrue(first.resetAlerts.none { it.accountId == "demo-claude" })

        val again = plan(accounts = expired, signInNotified = first.signInNotified.toSet())
        assertTrue(again.signInAlerts.isEmpty())

        val fixed = plan(signInNotified = first.signInNotified.toSet())
        assertEquals(listOf("demo-claude"), fixed.signInCancels)
    }

    @Test
    fun `an expired API key alert carries usesApiKey and its auth reason`() {
        val opencode =
            DemoData.manyAccounts(now)
                .first { it.account.provider == Provider.OpenCodeGo }
                .copy(lastError = QuotaErrorKind.Auth, authReason = AuthFailureReason.KeyExpired)

        val alert = plan(accounts = listOf(opencode)).signInAlerts.single()

        assertEquals("demo-opencode", alert.accountId)
        assertTrue(alert.usesApiKey)
        assertEquals("keyExpired", alert.authReason)

        val oauthAlert =
            plan(accounts = DemoData.accountsWithExpiredSignIn(now)).signInAlerts.single()
        assertFalse(oauthAlert.usesApiKey)
        assertNull(oauthAlert.authReason)
    }

    @Test
    fun `a sign-in alert is re-planned when an expired account's auth reason changes`() {
        val opencode =
            DemoData.manyAccounts(now).first { it.account.provider == Provider.OpenCodeGo }
        val genericAuth = opencode.copy(lastError = QuotaErrorKind.Auth, authReason = null)
        val keyExpired =
            opencode.copy(
                lastError = QuotaErrorKind.Auth,
                authReason = AuthFailureReason.KeyExpired,
            )

        val first = plan(accounts = listOf(genericAuth))
        assertNull(first.signInAlerts.single().authReason)
        assertEquals(listOf("demo-opencode"), first.signInNotified)

        val upgraded =
            plan(accounts = listOf(keyExpired), signInNotified = first.signInNotified.toSet())
        assertEquals("keyExpired", upgraded.signInAlerts.single().authReason)
        assertTrue(upgraded.signInCancels.isEmpty())
        assertEquals(listOf("demo-opencode:KeyExpired"), upgraded.signInNotified)

        val repeated =
            plan(accounts = listOf(keyExpired), signInNotified = upgraded.signInNotified.toSet())
        assertTrue(repeated.signInAlerts.isEmpty())

        val recovered =
            plan(accounts = listOf(opencode), signInNotified = upgraded.signInNotified.toSet())
        assertEquals(listOf("demo-opencode"), recovered.signInCancels)
        assertTrue(recovered.signInNotified.isEmpty())
    }

    @Test
    fun `resets that expire soon get one reminder a day before`() {
        val expires = now + 3.days
        val withResets = accounts.map { state ->
            if (state.account.provider != Provider.Codex) state
            else
                state.copy(
                    snapshot = state.snapshot!!.copy(resets = resets(expires, expires + 2.hours)),
                )
        }

        val reminders = plan(accounts = withResets).reminders

        assertEquals(1, reminders.size)
        assertEquals((expires - 1.days).epochSeconds, reminders.single().fireAtEpochSeconds)
        assertEquals(2, reminders.single().resets.size)
    }

    @Test
    fun `a reminder exposes exactly the reset keys it would mark as sent`() {
        val plan = plan(accounts = withCodexResets(now + 3.days, now + 3.days + 2.hours))

        assertEquals(plan.reminded.toSet(), plan.reminders.single().resetKeys.toSet())
        assertEquals(2, plan.reminders.single().resetKeys.size)
    }

    @Test
    fun `a reminder stays planned until it goes out`() {
        val withResets = withCodexResets(now + 3.days)

        val first = plan(accounts = withResets)
        val second = plan(accounts = withResets, reminded = first.reminded.toSet())

        assertEquals(1, first.reminders.size)
        assertEquals(first.reminders, second.reminders)
    }

    @Test
    fun `a reset already reminded about is not reminded again`() {
        val withResets = withCodexResets(now + 3.days)
        val first = plan(accounts = withResets)
        // The reminder went out at its time, a day before the reset expires.
        val later = now + 2.days + 1.hours

        val second = plan(accounts = withResets, reminded = first.reminded.toSet(), now = later)

        assertTrue(second.reminders.isEmpty())
    }

    @Test
    fun `reminders turned off and on again come back`() {
        val withResets = withCodexResets(now + 3.days)
        val first = plan(accounts = withResets)

        val off =
            plan(
                accounts = withResets,
                settings = AppSettings(resetExpiryReminders = false),
                reminded = first.reminded.toSet(),
            )
        val on = plan(accounts = withResets, reminded = off.reminded.toSet())

        assertTrue(off.reminders.isEmpty())
        assertEquals(first.reminders, on.reminders)
    }

    @Test
    fun `no reminders when the user turned them off`() {
        val withResets = accounts.map { state ->
            if (state.account.provider != Provider.Codex) state
            else state.copy(snapshot = state.snapshot!!.copy(resets = resets(now + 3.days)))
        }

        val plan = plan(accounts = withResets, settings = AppSettings(resetExpiryReminders = false))

        assertTrue(plan.reminders.isEmpty())
    }

    private fun withCodexResets(vararg expiries: Instant) = accounts.map { state ->
        if (state.account.provider != Provider.Codex) state
        else state.copy(snapshot = state.snapshot!!.copy(resets = resets(*expiries)))
    }

    private fun resets(vararg expiries: Instant) =
        ResetAvailability(
            listOf(
                ResetPool(
                    id = "pool",
                    label = "Resets",
                    available = expiries.size,
                    scope = ResetScope.of(WindowKind.Weekly),
                    expiries = expiries.toList(),
                ),
            ),
        )

    @Test
    fun `a limit that runs out offers its reset once and takes the offer back`() {
        val out = accounts.map { state ->
            if (state.account.id != "demo-grok") return@map state.copy(snapshot = null)
            val snapshot = state.snapshot!!
            val pool = ResetPool("p", "Resets", 1, ResetScope.of(WindowKind.Weekly))
            state.copy(
                snapshot =
                    snapshot.copy(
                        windows =
                            snapshot.windows.map {
                                if (it.id == "weekly") it.copy(usedPercent = 100.0) else it
                            },
                        resets = ResetAvailability(listOf(pool)),
                    ),
            )
        }

        val first = NotificationPlanner.resetOffers(out, now, emptyList())
        val offer = first.post.single()
        assertEquals("offer:demo-grok/weekly", offer.id)
        assertEquals(1, offer.limits.size)

        val again = NotificationPlanner.resetOffers(out, now, first.offered)
        assertTrue(again.post.isEmpty())
        assertEquals(first.offered, again.offered)

        // A failed sync neither takes the offer away nor makes it again.
        val offline = out.map { it.copy(lastError = QuotaErrorKind.Network) }
        val failed = NotificationPlanner.resetOffers(offline, now, first.offered)
        assertEquals(ResetOffersUi(emptyList(), emptyList(), first.offered), failed)

        val back = NotificationPlanner.resetOffers(accounts, now, first.offered)
        assertEquals(listOf("offer:demo-grok/weekly"), back.cancel)
        assertTrue(back.offered.none { it == "offer:demo-grok/weekly" })
    }
}
