package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveNotice
import dev.sebastiano.headroom.hub.protocol.LiveNoticeKind
import dev.sebastiano.headroom.hub.protocol.LiveNoticeReason
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetDeadline
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class HubAutoResetsTest {
    @TempDir lateinit var folder: Path

    @Test
    fun `without the setting no reset is used`() =
        hub(minutes = 0) {
            passUntil(EXPIRY + 1.hours)
            assertTrue(resets.sent.isEmpty())
            assertTrue(notices().isEmpty())
        }

    @Test
    fun `a reset is used shortly before it expires and the user hears about it`() = hub {
        passUntil(EXPIRY - 16.minutes)
        assertTrue(resets.sent.isEmpty())
        passUntil(EXPIRY - 13.minutes)
        assertEquals(listOf("soon"), resets.sent.map { it.second })
        val attempt = attempts().single()
        assertTrue(attempt.isAutomatic)
        assertEquals(LiveAttemptState.Used, attempt.state)
        val notice = notices().single()
        assertEquals(LiveNoticeKind.ResetUsed, notice.kind)
        assertEquals(EXPIRY.toEpochMilliseconds(), notice.expiresAt)
        assertTrue(notice.givenBack.isNotEmpty())

        passUntil(EXPIRY + 1.hours)
        assertEquals(1, resets.sent.size)
        assertEquals(1, notices().size)
    }

    @Test
    fun `resets that expire together are one opportunity also after a restart`() = hub {
        resets.resets = mapOf("a" to EXPIRY, "b" to EXPIRY + 30.seconds)
        passUntil(EXPIRY - 10.minutes)
        assertEquals(1, resets.sent.size)
        restart()
        passUntil(EXPIRY + 1.hours)
        assertEquals(1, resets.sent.size)
    }

    @Test
    fun `the next reset of the account waits until the numbers are new`() = hub {
        resets.resets = mapOf("a" to EXPIRY, "b" to EXPIRY + 90.seconds)
        val times = mutableListOf<Instant>()
        resets.beforeSend = { times += now() }
        passUntil(EXPIRY + 1.hours)
        assertEquals(listOf("a", "b"), resets.sent.map { it.second })
        assertTrue(times[1] - times[0] >= 3.minutes)
    }

    @Test
    fun `nothing starts with less than two minutes left`() =
        hub(minutes = 0) {
            passUntil(EXPIRY - 119.seconds)
            settings.value = settings.value.copy(useResetsMinutes = 60)
            passUntil(EXPIRY + 1.hours)
            assertTrue(resets.sent.isEmpty())
        }

    @Test
    fun `the clock of the provider counts when it is later`() =
        hub(minutes = 5) {
            resets.date = { now() + 4.minutes }
            passUntil(EXPIRY + 1.hours)
            assertTrue(resets.sent.isEmpty())
            assertEquals(LiveAttemptAnswer.TooLate, attempts().last().answer)
            assertEquals(LiveNoticeKind.ResetNotUsed, notices().single().kind)
        }

    @Test
    fun `without the time of the provider no reset is used`() = hub {
        resets.date = { null }
        passUntil(EXPIRY + 1.hours)
        assertTrue(resets.sent.isEmpty())
        val (failed, lost) = notices()
        assertEquals(LiveNoticeKind.ResetNotUsed, failed.kind)
        assertEquals(LiveNoticeReason.NoClock, failed.reason)
        assertTrue(failed.isTriedAgain)
        assertEquals(LiveNoticeKind.ResetLost, lost.kind)
    }

    @Test
    fun `a request ends when only one minute is left`() =
        hub(minutes = 5) {
            resets.beforeSend = { CompletableDeferred<Unit>().await() }
            // The provider's time may be a second later than its header says.
            passUntil(EXPIRY - 62.seconds)
            assertEquals(LiveAttemptState.Sending, attempts().single().state)
            passUntil(EXPIRY - 55.seconds)
            assertEquals(LiveAttemptState.Unconfirmed, attempts().single().state)
            passUntil(EXPIRY + 1.hours)
            assertEquals(1, resets.sent.size)
            assertEquals(LiveNoticeKind.ResetMayBeUsed, notices().single().kind)
        }

    @Test
    fun `the provider's client gets the deadline and the reset`() = hub {
        var expiry: Instant? = null
        resets.answer = {
            expiry = ResetDeadline.onlyResetExpiringAt()
            assertFalse(ResetDeadline.isOver())
            resets.use(it)
        }
        passUntil(EXPIRY - 10.minutes)
        assertEquals(EXPIRY, expiry)
    }

    @Test
    fun `a clear no is tried again and one failure is no news`() = hub {
        var tries = 0
        resets.answer = {
            if (++tries < 3) RedeemOutcome.RateLimited(retryAfter = null) else resets.use(it)
        }
        passUntil(EXPIRY - 10.minutes)
        assertEquals(3, resets.sent.map { it.first }.toSet().size)
        assertEquals(listOf(LiveNoticeKind.ResetUsed), notices().map { it.kind })
    }

    @Test
    fun `the time that the provider names is kept`() = hub {
        resets.answer = { RedeemOutcome.RateLimited(retryAfter = now() + 8.minutes) }
        passUntil(EXPIRY - 7.minutes)
        assertEquals(1, resets.sent.size)
        passUntil(EXPIRY - 5.minutes)
        assertEquals(2, resets.sent.size)
    }

    @Test
    fun `a wait that is longer than the reset lasts is the end of it`() = hub {
        resets.answer = { RedeemOutcome.RateLimited(retryAfter = now() + 1.hours) }
        passUntil(EXPIRY - 10.minutes)
        val notice = notices().single()
        assertEquals(LiveNoticeKind.ResetNotUsed, notice.kind)
        assertFalse(notice.isTriedAgain)
        passUntil(EXPIRY + 2.hours)
        assertEquals(1, resets.sent.size)
        assertEquals(1, notices().size)
    }

    @Test
    fun `a reset that is lost right after a wait is no silent loss`() = hub {
        // The hub looks 130 and 70 seconds before the end. The second time is too late for a try.
        resets.answer = { RedeemOutcome.RateLimited(retryAfter = EXPIRY - 125.seconds) }
        passUntil(EXPIRY - 5.seconds)
        assertEquals(1, resets.sent.size)
        assertTrue(notices().isEmpty())
        passUntil(EXPIRY + 1.hours)
        assertEquals(LiveNoticeKind.ResetLost, notices().single().kind)
    }

    @Test
    fun `a reset that the user has used in the last minutes is not lost`() = hub {
        resets.answer = { RedeemOutcome.RateLimited(retryAfter = EXPIRY - 125.seconds) }
        passUntil(EXPIRY - 3.minutes)
        assertEquals(1, resets.sent.size)
        resets.answer = { resets.use(it) }
        val ticket = accounts.resets.all.first().single().resets.tickets.getValue(POOL)
        accounts.resets.use(ACCOUNT, "k1", UseReset(POOL, ticket.id))
        passUntil(EXPIRY + 1.hours)
        assertEquals(listOf("soon", "soon"), resets.sent.map { it.second })
        assertTrue(notices().isEmpty())
    }

    @Test
    fun `a slow account does not stop the others`() = hub {
        addAccount("second")
        var isFirst = true
        resets.beforeSend = {
            if (isFirst) {
                isFirst = false
                CompletableDeferred<Unit>().await()
            }
        }
        passUntil(EXPIRY - 10.minutes)
        assertEquals(2, resets.sent.size)
    }

    @Test
    fun `a reset that can no longer be used is tried once`() = hub {
        resets.answer = { RedeemOutcome.Ineligible }
        passUntil(EXPIRY + 1.hours)
        assertEquals(1, resets.sent.size)
        val notice = notices().single()
        assertEquals(LiveNoticeReason.NotEligible, notice.reason)
        assertFalse(notice.isTriedAgain)
    }

    @Test
    fun `a lost answer is settled with the same key and no other reset`() = hub {
        resets.answer = { target ->
            resets.use(target)
            if (resets.sent.size == 1) RedeemOutcome.Unconfirmed else resets.use(target)
        }
        passUntil(EXPIRY - 10.minutes)
        assertEquals(1, resets.sent.toSet().size)
        assertEquals(2, resets.sent.size)
        assertEquals(LiveAttemptState.Used, attempts().single().state)
        assertEquals(LiveNoticeKind.ResetUsed, notices().single().kind)
    }

    @Test
    fun `a lost answer is only checked when a second request could use another reset`() =
        hub(provider = Provider.Grok) {
            resets.answer = { RedeemOutcome.Unconfirmed }
            passUntil(EXPIRY - 10.minutes)
            assertEquals(1, resets.sent.size)
            assertEquals(LiveNoticeKind.ResetMayBeUsed, notices().single().kind)
            resets.checked = { RedeemOutcome.Success(1, replayed = true) }
            passUntil(EXPIRY - 8.minutes)
            assertEquals(LiveAttemptState.Used, attempts().single().state)
            assertEquals(LiveNoticeKind.ResetUsed, notices().last().kind)
            assertEquals(1, resets.sent.size)
        }

    @Test
    fun `an attempt that the user has closed is not followed by another one`() =
        hub(provider = Provider.Grok) {
            resets.answer = { RedeemOutcome.Unconfirmed }
            passUntil(EXPIRY - 10.minutes)
            val key = attempts().single().attemptKey
            accounts.resets.settle(ACCOUNT, key, LiveAttemptAction.CLOSE)
            passUntil(EXPIRY + 1.hours)
            assertEquals(1, resets.sent.size)
        }

    @Test
    fun `an open attempt of the user stops the hub and the user hears about it`() = hub {
        val ticket = accounts.resets.all.first().single().resets.tickets.getValue(POOL)
        resets.answer = { RedeemOutcome.Unconfirmed }
        accounts.resets.use(ACCOUNT, "k1", UseReset(POOL, ticket.id))
        passUntil(EXPIRY - 5.minutes)
        assertEquals(1, resets.sent.size)
        assertEquals(LiveNoticeReason.Blocked, notices().single().reason)
        // Nobody knows if it was used, so the hub does not say that it is lost.
        passUntil(EXPIRY + 1.hours)
        assertEquals(LiveNoticeReason.Blocked, notices().single().reason)
    }

    @Test
    fun `without new numbers no reset is used`() = hub {
        resets.canRead = false
        passUntil(EXPIRY + 1.hours)
        assertTrue(resets.sent.isEmpty())
        val kinds = notices().map { it.kind to it.reason }
        assertEquals(LiveNoticeKind.ResetNotUsed to LiveNoticeReason.NotSynced, kinds.first())
        assertEquals(LiveNoticeKind.ResetLost, kinds.last().first)
    }

    @Test
    fun `a reset that the user has used is not replaced by the next one`() = hub {
        passUntil(EXPIRY - 15.minutes - 1.seconds)
        resets.used += "soon"
        passUntil(EXPIRY + 1.hours)
        assertTrue(resets.sent.isEmpty())
        assertTrue(notices().isEmpty())
    }

    @Test
    fun `turning it off right before the request uses nothing`() = hub {
        resets.date = {
            settings.value = settings.value.copy(useResetsMinutes = 0)
            now()
        }
        passUntil(EXPIRY + 1.hours)
        assertTrue(resets.sent.isEmpty())
        assertTrue(notices().isEmpty())
    }

    @Test
    fun `an account that may be the same as another one uses no resets`() = hub {
        val saved = assertNotNull(database.credentialDao().byId(ACCOUNT))
        val unsure = CredentialEntity(saved.id, saved.revision, saved.sealed, unsure = true)
        database.credentialDao().upsert(unsure)
        passUntil(EXPIRY + 1.hours)
        assertTrue(resets.sent.isEmpty())
    }

    @Test
    fun `a notice that a stop has prevented comes after the restart`() = hub {
        val row =
            ResetAttemptEntity(
                attemptKey = "k",
                accountId = ACCOUNT,
                provider = Provider.Codex.id,
                poolId = POOL,
                poolLabel = "Reset",
                ticket = "",
                at = now().toEpochMilliseconds(),
                changedAt = now().toEpochMilliseconds(),
                state = LiveAttemptState.Used,
                expiresAt = EXPIRY.toEpochMilliseconds(),
                isAutomatic = true,
            )
        database.resetAttemptDao().save(row)
        restart()
        passUntil(now() + 1.minutes)
        assertEquals(LiveNoticeKind.ResetUsed, notices().single().kind)
    }

    private fun hub(
        minutes: Int = 15,
        provider: Provider = Provider.Codex,
        test: suspend Fixture.() -> Unit,
    ) = runTest {
        val database = HubDatabase.open(folder, UnconfinedTestDispatcher(testScheduler))
        val fixture = Fixture(this, database, provider, minutes)
        try {
            fixture.addAccount()
            fixture.accounts.start()
            fixture.test()
        } finally {
            fixture.accounts.stop()
            database.close()
        }
    }

    private class Fixture(
        val scope: TestScope,
        val database: HubDatabase,
        private val provider: Provider,
        minutes: Int,
    ) {
        val settings =
            MutableStateFlow(
                LiveSettings(
                    syncMinutes = 15,
                    keepLongHistory = true,
                    useResetsMinutes = minutes,
                ),
            )
        val resets =
            FakeResets(provider).apply {
                resets = mapOf("soon" to EXPIRY, "later" to START + 9.days)
                date = ::now
                time = scope.testScheduler.timeSource
            }
        private val claude = FakeClaude(::now, provider)
        var accounts = open()
            private set

        fun now(): Instant = START + scope.currentTime.milliseconds

        private fun open() =
            HubAccounts(
                database,
                SecretBox(ByteArray(MASTER_KEY_BYTES)),
                claude.access(resets.clients),
                settings,
                object : Clock {
                    override fun now(): Instant = this@Fixture.now()
                },
                UnconfinedTestDispatcher(scope.testScheduler),
            )

        suspend fun restart() {
            accounts.stop()
            accounts = open()
            accounts.resets.recover()
            accounts.start()
        }

        suspend fun addAccount(id: String = ACCOUNT) {
            val credential = credential("access-$id").copy(provider = provider, accountId = id)
            assertNotNull(accounts.tokens.save(credential, expectedRevision = null))
            accounts.repository.addAccount(Account(id, provider, "$id@example.com"))
            accounts.repository.refresh(id)
        }

        fun passUntil(time: Instant) {
            val left: Duration = time - now()
            scope.advanceTimeBy(left)
            scope.testScheduler.runCurrent()
        }

        suspend fun attempts() = database.resetAttemptDao().ofAccount(ACCOUNT)

        suspend fun notices(): List<LiveNotice> = accounts.notices.after(0).notices
    }

    private companion object {
        val EXPIRY = START + 5.hours + 10.seconds
    }
}
