package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetUseSource
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNotEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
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
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class HubResetsTest {
    @TempDir lateinit var folder: Path

    @Test
    fun `a used reset is saved with its history and the next one gets a new ticket`() = hub {
        val ticket = assertNotNull(ticket())
        val attempt = use("k1", ticket)
        assertEquals(LiveAttemptState.Used, attempt.state)
        assertEquals(1, attempt.resetsLeft)
        assertEquals(listOf("k1" to "soon"), resets.sent)
        assertNull(ticket())

        val event = database.events(::now).single()
        assertEquals(ResetUseSource.Headroom, event.source)
        assertEquals(START + 1.days, event.expiresAt)

        pass(3.seconds)
        val next = assertNotNull(ticket())
        assertNull(next.usedAt)
        assertNotEquals(ticket.id, next.id)
        assertEquals(1, pool().available)
    }

    @Test
    fun `the same request again gives the same attempt and sends nothing`() = hub {
        val ticket = assertNotNull(ticket())
        val first = use("k1", ticket)
        assertEquals(first, use("k1", ticket))
        pass(1.hours)
        assertEquals(LiveAttemptState.Used, use("k1", ticket).state)
        assertEquals(1, resets.sent.size)
        assertEquals(
            ResetReply.Refused(ResetRefusalReason.OtherRequest),
            accounts.resets.use(ACCOUNT, "k1", UseReset(POOL, assertNotNull(ticket()).id)),
        )
        assertEquals(1, resets.sent.size)
    }

    @Test
    fun `two devices with the same numbers use one reset`() = hub {
        val answer = CompletableDeferred<Unit>()
        resets.beforeSend = { answer.await() }
        val ticket = assertNotNull(ticket())
        val first = scope.async { use("k1", ticket) }
        val again = scope.async { use("k1", ticket) }
        pass(1.seconds)
        assertNull(ticket())
        assertEquals(LiveAttemptState.Sending, shown().single().state)
        assertRefused(ResetRefusalReason.Busy, "k2", ticket)
        answer.complete(Unit)
        assertEquals(first.await(), again.await())
        assertRefused(ResetRefusalReason.OldTicket, "k2", ticket)
        pass(1.minutes)
        assertRefused(ResetRefusalReason.OldTicket, "k2", ticket)
        assertEquals(1, resets.sent.size)
    }

    @Test
    fun `an attempt goes on when the device goes away`() = hub {
        val answer = CompletableDeferred<Unit>()
        resets.beforeSend = { answer.await() }
        val ticket = assertNotNull(ticket())
        val caller = scope.launch { use("k1", ticket) }
        pass(1.seconds)
        caller.cancel()
        answer.complete(Unit)
        pass(1.seconds)
        assertEquals(LiveAttemptState.Used, shown().single().state)
    }

    @Test
    fun `a ticket ends when a sync finds other resets`() = hub {
        val ticket = assertNotNull(ticket())
        accounts.repository.refresh(ACCOUNT)
        assertEquals(ticket, ticket())
        resets.used += "soon"
        accounts.repository.refresh(ACCOUNT)
        assertRefused(ResetRefusalReason.OldTicket, "k1", ticket)
        assertNotEquals(ticket, ticket())
        assertTrue(resets.sent.isEmpty())
    }

    @Test
    fun `nothing is used when the provider has other resets than the user saw`() = hub {
        val ticket = assertNotNull(ticket())
        resets.used += "soon"
        val attempt = use("k1", ticket)
        assertEquals(LiveAttemptState.NotUsed, attempt.state)
        assertEquals(LiveAttemptAnswer.Changed, attempt.answer)
        assertTrue(resets.sent.isEmpty())
        assertNotEquals(ticket, ticket())
        assertEquals(1, pool().available)
        // The request may come once more, and is still over.
        assertEquals(attempt, use("k1", ticket))
    }

    @Test
    fun `a clear no uses nothing and lets the user try again`() = hub {
        resets.answer = { RedeemOutcome.RateLimited(START + 5.minutes) }
        val attempt = use("k1", assertNotNull(ticket()))
        assertEquals(LiveAttemptState.NotUsed, attempt.state)
        assertEquals(LiveAttemptAnswer.RateLimited, attempt.answer)
        assertEquals((START + 5.minutes).toEpochMilliseconds(), attempt.retryAt)
        assertNotNull(ticket())
        assertTrue(database.events(::now).isEmpty())
    }

    @Test
    fun `an attempt that is not clear stops all others until the user closes it`() = hub {
        val ticket = assertNotNull(ticket())
        resets.answer = { RedeemOutcome.Unconfirmed }
        assertEquals(LiveAttemptState.Unconfirmed, use("k1", ticket).state)
        pass(1.hours)
        assertNull(ticket())
        assertRefused(ResetRefusalReason.Busy, "k2", ticket)
        assertEquals(setOf("retry", "close"), shown().single().actions)
        assertEquals(LiveAttemptState.Closed, settle("k1", LiveAttemptAction.CLOSE).state)
        assertNotNull(ticket())
        assertRefused(ResetRefusalReason.OldTicket, "k2", ticket)
        assertEquals(LiveAttemptState.Closed, settle("k1", LiveAttemptAction.RETRY).state)
        assertEquals(1, resets.sent.size)
    }

    @Test
    fun `a retry sends the same key and reset and a no does not make it clear`() = hub {
        resets.answer = { RedeemOutcome.Unconfirmed }
        use("k1", assertNotNull(ticket()))
        resets.resets += "sooner" to START + 5.hours
        resets.answer = { RedeemOutcome.NoCredit }
        val refused = settle("k1", LiveAttemptAction.RETRY)
        assertEquals(LiveAttemptState.Unconfirmed, refused.state)
        assertEquals(LiveAttemptAnswer.NoReset, refused.answer)
        resets.answer = { resets.use(it) }
        pass(10.minutes)
        val used = settle("k1", LiveAttemptAction.RETRY)
        assertEquals(LiveAttemptState.Used, used.state)
        assertNull(used.answer)
        assertEquals(List(3) { "k1" to "soon" }, resets.sent)
        assertEquals(START, database.events(::now).single().at)
    }

    @Test
    fun `a check finds out what happened and sends nothing`() =
        hub(Provider.Grok) {
            resets.answer = { RedeemOutcome.Unconfirmed }
            use("k1", assertNotNull(ticket()))
            assertEquals(setOf("check", "close"), shown().single().actions)
            assertEquals(
                ResetReply.Refused(ResetRefusalReason.NotPossible),
                accounts.resets.settle(ACCOUNT, "k1", LiveAttemptAction.RETRY),
            )
            val unclear = settle("k1", LiveAttemptAction.CHECK)
            assertEquals(LiveAttemptState.Unconfirmed, unclear.state)
            resets.checked = { RedeemOutcome.Success(1, replayed = true) }
            assertEquals(LiveAttemptState.Used, settle("k1", LiveAttemptAction.CHECK).state)
            assertEquals(1, resets.sent.size)
        }

    @Test
    fun `a request that ran when the hub stopped is not clear after a restart`() = hub {
        val ticket = assertNotNull(ticket())
        resets.beforeSend = { CompletableDeferred<Unit>().await() }
        scope.launch { accounts.resets.use(ACCOUNT, "k1", UseReset(POOL, ticket.id)) }
        pass(1.seconds)
        accounts.stop()
        // As after a power failure: the hub could write nothing more.
        val row = assertNotNull(database.resetAttemptDao().byKey("k1"))
        database.resetAttemptDao().save(row.copy(state = LiveAttemptState.Sending))

        accounts = open()
        accounts.resets.recover()
        assertEquals(LiveAttemptState.Unconfirmed, shown().single().state)
        assertNull(ticket())
        assertRefused(ResetRefusalReason.Busy, "k2", ticket)
    }

    @Test
    fun `a hub that stops waits for the answer of the provider`() = hub {
        val ticket = assertNotNull(ticket())
        val answer = CompletableDeferred<Unit>()
        resets.beforeSend = { answer.await() }
        scope.launch { accounts.resets.use(ACCOUNT, "k1", UseReset(POOL, ticket.id)) }
        pass(1.seconds)
        val stopped = scope.async { accounts.stop() }
        pass(1.seconds)
        assertFalse(stopped.isCompleted)
        answer.complete(Unit)
        stopped.await()
        assertEquals(LiveAttemptState.Used, database.resetAttemptDao().byKey("k1")?.state)
    }

    @Test
    fun `a used reset that the provider still shows needs a warning after ten minutes`() = hub {
        resets.showsUsed = true
        val ticket = assertNotNull(ticket())
        use("k1", ticket)
        pass(9.minutes)
        accounts.repository.refresh(ACCOUNT)
        assertNull(ticket())
        pass(2.minutes)
        val doubtful = assertNotNull(ticket())
        assertEquals(START, doubtful.usedAt)
        assertRefused(ResetRefusalReason.OldTicket, "k2", ticket)

        resets.showsUsed = false
        accounts.repository.refresh(ACCOUNT)
        assertRefused(ResetRefusalReason.OldTicket, "k2", doubtful)
        assertNull(assertNotNull(ticket()).usedAt)
    }

    @Test
    fun `old resets that a failed read leaves do not give a ticket`() = hub {
        use("k1", assertNotNull(ticket()))
        resets.canRead = false
        pass(3.minutes)
        assertEquals(2, pool().available)
        assertNull(ticket())
    }

    @Test
    fun `an old list gives no ticket when the used reset expires`() = hub {
        use("k1", assertNotNull(ticket()))
        resets.canRead = false
        pass(1.days + 1.hours)
        assertEquals(2, pool().available)
        assertNotNull(assertNotNull(ticket()).usedAt)
        resets.canRead = true
        accounts.repository.refresh(ACCOUNT)
        assertEquals(1, pool().available)
        assertNull(assertNotNull(ticket()).usedAt)
    }

    @Test
    fun `an attempt that is not clear closes when its reset has expired`() = hub {
        resets.answer = { RedeemOutcome.Unconfirmed }
        use("k1", assertNotNull(ticket()))
        pass(1.days - 1.minutes)
        assertEquals(LiveAttemptState.Unconfirmed, shown().single().state)
        resets.used += "soon"
        pass(20.minutes)
        val closed = shown().single()
        assertEquals(LiveAttemptState.Closed, closed.state)
        assertEquals(LiveAttemptAnswer.Expired, closed.answer)
        assertNotNull(ticket())
        pass(1.days)
        assertTrue(shown().isEmpty())
        assertNotNull(database.resetAttemptDao().byKey("k1"))
    }

    @Test
    fun `an account that may be the same as another one uses no resets`() = hub {
        val ticket = assertNotNull(ticket())
        val saved = assertNotNull(database.credentialDao().byId(ACCOUNT))
        val unsure = CredentialEntity(saved.id, saved.revision, saved.sealed, unsure = true)
        database.credentialDao().upsert(unsure)
        assertNull(ticket())
        assertRefused(ResetRefusalReason.OldTicket, "k1", ticket)
        assertTrue(resets.sent.isEmpty())
    }

    @Test
    fun `an account or attempt that is not there`() = hub {
        val request = UseReset(POOL, assertNotNull(ticket()).id)
        assertEquals(ResetReply.Unknown, accounts.resets.use("other", "k1", request))
        use("k1", assertNotNull(ticket()))
        val close = LiveAttemptAction.CLOSE
        assertEquals(ResetReply.Unknown, accounts.resets.settle(ACCOUNT, "k2", close))
        assertEquals(ResetReply.Unknown, accounts.resets.settle("other", "k1", close))
    }

    private fun hub(provider: Provider = Provider.Codex, test: suspend Fixture.() -> Unit) =
        runTest {
            val database = HubDatabase.open(folder, UnconfinedTestDispatcher(testScheduler))
            val fixture = Fixture(this, database, provider)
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
    ) {
        val resets =
            FakeResets(provider).apply {
                resets = mapOf("soon" to START + 1.days, "later" to START + 9.days)
            }
        private val claude = FakeClaude(::now, provider)
        var accounts = open()

        fun now(): Instant = START + scope.currentTime.milliseconds

        fun open() =
            HubAccounts(
                database,
                SecretBox(ByteArray(MASTER_KEY_BYTES)),
                claude.access(resets.clients),
                MutableStateFlow(LiveSettings(syncMinutes = 15, keepLongHistory = true)),
                object : Clock {
                    override fun now(): Instant = this@Fixture.now()
                },
                UnconfinedTestDispatcher(scope.testScheduler),
            )

        suspend fun addAccount() {
            val credential = credential().copy(provider = provider)
            assertNotNull(accounts.tokens.save(credential, expectedRevision = null))
            accounts.repository.addAccount(Account(ACCOUNT, provider, "somebody@example.com"))
            accounts.repository.refresh(ACCOUNT)
        }

        fun pass(time: Duration) {
            scope.advanceTimeBy(time)
            scope.testScheduler.runCurrent()
        }

        private suspend fun account(): HubAccount {
            scope.testScheduler.runCurrent()
            return accounts.resets.all.first().single()
        }

        suspend fun ticket(): PoolTicket? = account().resets.tickets[POOL]

        suspend fun shown() = account().resets.attempts

        suspend fun pool() = assertNotNull(account().state.snapshot?.resets).pools.single()

        suspend fun use(key: String, ticket: PoolTicket): ResetAttemptEntity =
            assertIs<ResetReply.Attempt>(
                    accounts.resets.use(ACCOUNT, key, UseReset(POOL, ticket.id)),
                )
                .attempt

        suspend fun settle(key: String, action: String): ResetAttemptEntity =
            assertIs<ResetReply.Attempt>(accounts.resets.settle(ACCOUNT, key, action)).attempt

        suspend fun assertRefused(reason: ResetRefusalReason, key: String, ticket: PoolTicket) {
            val request = UseReset(POOL, ticket.id)
            assertEquals(ResetReply.Refused(reason), accounts.resets.use(ACCOUNT, key, request))
        }
    }
}
