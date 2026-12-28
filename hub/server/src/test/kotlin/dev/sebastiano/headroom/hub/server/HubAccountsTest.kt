package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaResult
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Clock
import kotlin.time.Duration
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
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class HubAccountsTest {
    @TempDir lateinit var folder: Path

    @Test
    fun `an account is synced at once and then every 15 minutes`() = hub {
        addAccount()
        accounts.start()
        pass(31.minutes)
        assertEquals(listOf(0.minutes, 15.minutes, 30.minutes), syncTimes())
        assertEquals("access-1", claude.fetches.first().second)
        val state = accounts.repository.current().single()
        assertEquals(START + 30.minutes, state.snapshot?.fetchedAt)
        assertNull(state.lastError)
    }

    @Test
    fun `an account that somebody adds later is synced too`() = hub {
        accounts.start()
        pass(3.minutes)
        addAccount()
        pass(1.seconds)
        assertEquals(listOf(3.minutes), syncTimes())
    }

    @Test
    fun `nobody sees a hub without accounts while it reads them`() = hub {
        addAccount()
        // This one does not read the accounts before somebody asks for them.
        val restarted = open(StandardTestDispatcher(scope.testScheduler))
        assertEquals(ACCOUNT, restarted.all.first().single().state.account.id)
        restarted.stop()
    }

    @Test
    fun `the time between syncs can change while the hub runs`() = hub {
        addAccount()
        accounts.start()
        pass(1.minutes)
        settings.value = settings.value.copy(syncMinutes = 60)
        pass(59.minutes)
        assertEquals(listOf(0.minutes, 60.minutes), syncTimes())
        settings.value = settings.value.copy(syncMinutes = 0)
        pass(300.minutes)
        assertEquals(2, syncTimes().size)
    }

    @Test
    fun `a failed sync gets one more try and then waits`() = hub {
        claude.answer = { QuotaResult.Failure(QuotaErrorKind.Network, "") }
        addAccount()
        accounts.start()
        pass(17.minutes)
        assertEquals(listOf(0.seconds, 90.seconds, 990.seconds), syncTimes())
    }

    @Test
    fun `a sign-in that the provider refuses is not tried again soon`() = hub {
        claude.answer = { QuotaResult.Failure(QuotaErrorKind.Auth, "") }
        addAccount()
        accounts.start()
        pass(14.minutes)
        assertEquals(listOf(Duration.ZERO), syncTimes())
    }

    @Test
    fun `a sync follows a reset`() = hub {
        claude.answer = { QuotaResult.Success(snapshot(now(), resetsAt = START + 4.minutes)) }
        addAccount()
        accounts.start()
        pass(10.minutes)
        assertEquals(listOf(0.seconds, 255.seconds), syncTimes())
    }

    @Test
    fun `new tokens are saved although the caller has gone`() = hub {
        val answer = CompletableDeferred<Unit>()
        claude.beforeNewTokens = { answer.await() }
        addAccount(expired = true)
        val caller = scope.launch { accounts.repository.refresh(ACCOUNT) }
        pass(1.seconds)
        assertEquals(1, claude.refreshes)
        caller.cancel()
        answer.complete(Unit)
        pass(1.seconds)
        assertEquals("refresh-new", accounts.tokens.load(ACCOUNT)?.refreshToken)
        assertTrue(claude.fetches.isEmpty())
    }

    @Test
    fun `a hub that stops waits for new tokens`() = hub {
        val answer = CompletableDeferred<Unit>()
        claude.beforeNewTokens = { answer.await() }
        addAccount(expired = true)
        accounts.start()
        pass(1.seconds)
        val stopped = scope.async { accounts.stop() }
        pass(1.seconds)
        assertTrue(stopped.isActive)
        answer.complete(Unit)
        stopped.await()
        assertEquals("refresh-new", accounts.tokens.load(ACCOUNT)?.refreshToken)
    }

    @Test
    fun `a hub that cannot wait longer knows after its restart what happened`() = hub {
        claude.beforeNewTokens = { CompletableDeferred<Unit>().await() }
        addAccount(expired = true)
        accounts.start()
        pass(1.seconds)
        accounts.stop()
        assertTrue(accounts.tokens.wasInterrupted(ACCOUNT))

        val restarted = open()
        claude.beforeNewTokens = { throw AuthException.Rejected(400, "invalid_grant", "used") }
        restarted.repository.refresh(ACCOUNT)
        assertTrue(restarted.repository.current().single().isSignInExpired)
        assertTrue(restarted.tokens.wasInterrupted(ACCOUNT))
        restarted.stop()
    }

    private fun hub(test: suspend Fixture.() -> Unit) = runTest {
        val database = HubDatabase.open(folder, UnconfinedTestDispatcher(testScheduler))
        val fixture = Fixture(this, database)
        try {
            fixture.test()
        } finally {
            fixture.accounts.stop()
            database.close()
        }
    }

    private class Fixture(val scope: TestScope, private val database: HubDatabase) {
        val claude = FakeClaude(::now)
        val settings = MutableStateFlow(LiveSettings(syncMinutes = 15, keepLongHistory = true))
        val accounts = open()

        fun now(): Instant = START + scope.currentTime.milliseconds

        fun open(context: CoroutineContext = UnconfinedTestDispatcher(scope.testScheduler)) =
            HubAccounts(
                database,
                SecretBox(ByteArray(MASTER_KEY_BYTES)),
                claude.access(),
                settings,
                object : Clock {
                    override fun now(): Instant = this@Fixture.now()
                },
                context,
            )

        suspend fun addAccount(expired: Boolean = false) {
            val credential = credential(expiresAt = START.takeIf { expired })
            assertNotNull(accounts.tokens.save(credential, expectedRevision = null))
            accounts.repository.addAccount(
                Account(ACCOUNT, Provider.Claude, "somebody@example.com"),
            )
        }

        fun pass(time: Duration) {
            scope.advanceTimeBy(time)
            scope.testScheduler.runCurrent()
        }

        fun syncTimes(): List<Duration> = claude.fetches.map { it.first - START }
    }
}
