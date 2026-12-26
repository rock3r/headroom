package dev.sebastiano.headroom.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant

class ResetAttemptsTest {
    private var now = Instant.parse("2026-09-30T10:00:00Z")
    private val expiry = now + 5.days

    /** Keeps what is saved, as a file would across a process restart. */
    private class FakeStore : ResetAttemptStore {
        var saved: List<ResetAttempt> = emptyList()
        var works = true

        override fun load(): List<ResetAttempt> = saved

        override fun save(attempts: List<ResetAttempt>): Boolean {
            if (works) saved = attempts
            return works
        }
    }

    private val store = FakeStore()

    private fun attempts() = ResetAttempts(clock = { now }, store = store)

    private fun attempt(
        key: String = "key-1",
        account: String = "acc-1",
        expiresAt: Instant? = expiry,
    ) = ResetAttempt(account, "codex", key, now, ResetTarget("credit-a", expiresAt, 2))

    private fun next(expiresAt: Instant = expiry) = ResetTarget("credit-a", expiresAt, 2)

    @Test
    fun `an attempt is saved as open and survives a restart`() {
        assertTrue(attempts().start(attempt()))
        now += 3.days

        assertEquals(attempt().copy(at = now - 3.days), attempts().open("acc-1"))
        assertNull(attempts().open("acc-2"))
    }

    @Test
    fun `an attempt that cannot be saved does not start`() {
        store.works = false
        val attempts = attempts()

        assertFalse(attempts.start(attempt()))
        assertNull(attempts.open("acc-1"))
    }

    @Test
    fun `an attempt that used nothing leaves no trace`() {
        val attempts = attempts()
        attempts.start(attempt())
        attempts.remove("key-1")

        assertEquals(emptyList(), store.saved)
        assertFalse(attempts.isSpent("acc-1", "codex", next()))
    }

    @Test
    fun `a used or closed attempt is not open but its reset counts as spent`() {
        val finish =
            listOf<(ResetAttempts) -> Unit>({ it.markUsed("key-1") }, { it.close("key-1") })
        finish.forEach {
            store.saved = emptyList()
            attempts().start(attempt())
            it(attempts())

            assertNull(attempts().open("acc-1"))
            assertTrue(attempts().isSpent("acc-1", "codex", next(expiry + 30.seconds)))
            assertFalse(attempts().isSpent("acc-1", "codex", next(expiry + 1.days)))
            assertFalse(attempts().isSpent("acc-1", "other", next()))
            assertFalse(attempts().isSpent("acc-2", "codex", next()))
        }
    }

    @Test
    fun `an open attempt ends when its reset expires`() {
        val attempts = attempts()
        attempts.start(attempt())
        now = expiry

        assertNull(attempts.open("acc-1"))
        attempts.start(attempt(key = "key-2", account = "acc-2", expiresAt = expiry + 1.days))
        assertEquals(listOf("key-2"), store.saved.map { it.key })
    }

    @Test
    fun `an open attempt whose reset has no expiry waits for the user`() {
        val attempts = attempts()
        attempts.start(attempt(expiresAt = null))
        now += 365.days
        assertEquals("key-1", attempts.open("acc-1")?.key)

        attempts.close("key-1")
        assertNull(attempts.open("acc-1"))
    }

    @Test
    fun `an attempt of an older version blocks for the ten minutes it did then`() {
        store.saved = listOf(ResetAttempt("acc-1", "codex", "old", now, target = null))
        now += 9.minutes
        assertEquals("old", attempts().open("acc-1")?.key)
        now += 1.minutes
        assertNull(attempts().open("acc-1"))
    }

    @Test
    fun `Codex Grok Z_AI and Claude resets can be redeemed`() {
        val redeemable = setOf(Provider.Codex, Provider.Grok, Provider.ZAi, Provider.Claude)
        Provider.entries.forEach { assertEquals(it in redeemable, it.canRedeemResets(), "$it") }
    }

    @Test
    fun `only Codex resends and only Claude and Grok can be checked`() {
        assertEquals(listOf(Provider.Codex), Provider.entries.filter { it.canSendResetAgain() })
        assertEquals(
            setOf(Provider.Claude, Provider.Grok),
            Provider.entries.filter { it.canCheckReset() }.toSet(),
        )
    }
}
