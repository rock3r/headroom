package dev.sebastiano.headroom.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

class OutlookTest {
    private val now = Instant.parse("2026-12-24T12:00:00Z")

    @Test
    fun `accounts with room to spare are clear`() {
        val outlook = Outlook.of(listOf(account("claude", weekly(20.0, 5.days))), now)

        assertEquals(Outlook.Headline.Clear, outlook.headline)
    }

    @Test
    fun `no usage yet is unknown rather than clear`() {
        val empty = account("claude").copy(snapshot = null)

        assertEquals(Outlook.Headline.Unknown, Outlook.of(listOf(empty), now).headline)
        assertEquals(Outlook.Headline.Unknown, Outlook.of(emptyList(), now).headline)
    }

    @Test
    fun `a full limit says until when`() {
        val full = account("claude", weekly(100.0, 2.days))

        assertEquals(
            Outlook.Headline.LimitReached(full.account, now + 2.days),
            Outlook.of(listOf(full), now).headline,
        )
    }

    @Test
    fun `a full session blocks an account whose week has room`() {
        val full = account("claude", weekly(30.0, 4.days), session(100.0, 1.hours))

        assertEquals(
            Outlook.Headline.LimitReached(full.account, now + 1.hours),
            Outlook.of(listOf(full), now).headline,
        )
    }

    @Test
    fun `an account with both limits full is back when the later one resets`() {
        val full = account("claude", weekly(100.0, 2.days), session(100.0, 1.hours))

        assertEquals(
            Outlook.Headline.LimitReached(full.account, now + 2.days),
            Outlook.of(listOf(full), now).headline,
        )
    }

    @Test
    fun `a full limit for one model does not block the account`() {
        val opus = weekly(100.0, 2.days).copy(id = "opus", label = "Weekly · Opus")
        val state = account("claude", weekly(30.0, 2.days), opus)

        assertEquals(Outlook.Headline.Clear, Outlook.of(listOf(state), now).headline)
    }

    @Test
    fun `an account over pace says when it runs out`() {
        // Two days in and half used: full two days from now, three days before the reset.
        val fast = account("claude", weekly(50.0, 5.days))

        assertEquals(
            Outlook.Headline.RunningOut(fast.account, now + 2.days),
            Outlook.of(listOf(fast), now).headline,
        )
    }

    @Test
    fun `the first account to run out leads`() {
        val later = account("claude", weekly(50.0, 5.days))
        val sooner = account("codex", weekly(70.0, 5.days))

        val headline = Outlook.of(listOf(later, sooner), now).headline

        assertEquals("codex", (headline as Outlook.Headline.RunningOut).account.id)
    }

    @Test
    fun `a window that barely started does not cry wolf`() {
        val fresh = account("claude", weekly(1.0, 1.days), session(12.0, 5.hours - 10.minutes))

        assertEquals(Outlook.Headline.Clear, Outlook.of(listOf(fresh), now).headline)
    }

    @Test
    fun `nearly full but on pace is tight`() {
        val tight = account("claude", weekly(88.0, 15.hours))

        assertEquals(
            Outlook.Headline.Tight(tight.account, now + 15.hours),
            Outlook.of(listOf(tight), now).headline,
        )
    }

    @Test
    fun `a full limit leads over one that is running out`() {
        val fast = account("claude", weekly(50.0, 5.days))
        val full = account("codex", weekly(100.0, 5.days))

        val headline = Outlook.of(listOf(fast, full), now).headline

        assertEquals("codex", (headline as Outlook.Headline.LimitReached).account.id)
    }

    @Test
    fun `an expired sign-in is only the headline when no live account has a problem`() {
        val expired = account("grok", weekly(100.0, 5.days)).copy(lastError = QuotaErrorKind.Auth)
        val fine = account("claude", weekly(10.0, 5.days))
        val full = account("codex", weekly(100.0, 5.days))

        assertEquals(
            Outlook.Headline.SignInNeeded(expired.account),
            Outlook.of(listOf(expired, fine), now).headline,
        )
        assertEquals(
            Outlook.Headline.LimitReached(full.account, now + 5.days),
            Outlook.of(listOf(expired, full), now).headline,
        )
    }

    @Test
    fun `a limit whose reset time passed says nothing until the next sync`() {
        val passed = account("claude", weekly(100.0, (-1).minutes))

        assertEquals(Outlook.Headline.Unknown, Outlook.of(listOf(passed), now).headline)
    }

    @Test
    fun `unlimited and informational limits never press but still count as known`() {
        val unlimited = account("claude", weekly(98.0, 2.days).copy(isUnlimited = true))
        val credit = account("codex", weekly(100.0, 2.days).copy(kind = WindowKind.Credit))

        assertEquals(Outlook.Headline.Clear, Outlook.of(listOf(unlimited), now).headline)
        assertEquals(Outlook.Headline.Clear, Outlook.of(listOf(credit), now).headline)
    }

    @Test
    fun `a limit is only full at 100 percent as the numbers on screen say`() {
        val nearly = account("claude", weekly(99.7, 10.minutes))

        assertEquals(
            Outlook.Headline.Tight(nearly.account, now + 10.minutes),
            Outlook.of(listOf(nearly), now).headline,
        )
    }

    @Test
    fun `the tightest limit is the most used one that can stop the user`() {
        val claude = account("claude", weekly(10.0, 5.days), session(84.0, 30.minutes))
        val unlimited = account("codex", weekly(98.0, 2.days).copy(isUnlimited = true))
        val expired = account("grok", weekly(95.0, 5.days)).copy(lastError = QuotaErrorKind.Auth)

        val outlook = Outlook.of(listOf(claude, unlimited, expired), now)

        assertEquals(84.0, outlook.tightestUsedPercent)
        assertNull(Outlook.of(listOf(unlimited), now).tightestUsedPercent)
    }

    @Test
    fun `the roomiest account is the one with the most left in its tightest limit`() {
        val sessionFull = account("claude", weekly(5.0, 5.days), session(95.0, 1.hours))
        val half = account("codex", weekly(50.0, 1.days))

        assertEquals(
            Outlook.Room(half.account, leftPercent = 50.0),
            Outlook.of(listOf(sessionFull, half), now).roomiest,
        )
    }

    @Test
    fun `there is no roomiest account to suggest when there is only one or all are full`() {
        val one = account("claude", weekly(5.0, 5.days))
        val full = account("codex", weekly(100.0, 5.days))

        assertNull(Outlook.of(listOf(one), now).roomiest)
        assertNull(Outlook.of(listOf(full, full), now).roomiest)
    }

    private fun weekly(used: Double, resetsIn: Duration) =
        QuotaWindow("weekly", "Weekly", WindowKind.Weekly, used, now + resetsIn, 7.days)

    private fun session(used: Double, resetsIn: Duration) =
        QuotaWindow("session", "Session", WindowKind.Session, used, now + resetsIn, 5.hours)

    private fun account(id: String, vararg windows: QuotaWindow): AccountState {
        val provider = checkNotNull(Provider.fromId(id))
        return AccountState(
            Account(id, provider, "sam@example.com"),
            QuotaSnapshot(provider, id, null, windows.toList(), now),
        )
    }
}
