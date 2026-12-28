package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAsk
import dev.sebastiano.headroom.hub.protocol.LiveAskAnswer
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.quota.AskAnswer
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.ResetAsker
import dev.sebastiano.headroom.quota.ResetClients
import java.nio.file.Path
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.currentTime
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

@OptIn(ExperimentalCoroutinesApi::class)
class HubAsksTest {
    @TempDir lateinit var folder: Path

    @Test
    fun `a granted reset comes with new numbers`() = hub {
        val before = fetches()
        assertEquals(answer(LiveAskAnswer.Granted), ask("k1"))
        assertEquals(before + 1, fetches())
        assertEquals(listOf("k1"), asker.keys)
    }

    @Test
    fun `the same request again asks only once`() = hub {
        val first = ask("k1")
        assertEquals(first, ask("k1"))
        assertEquals(listOf("k1"), asker.keys)
        ask("k2")
        assertEquals(listOf("k1", "k2"), asker.keys)
    }

    @Test
    fun `nobody asks before the time that the provider said`() = hub {
        val next = START + 7.minutes
        asker.answer = { AskAnswer(AskOutcome.NotYet(next), nextAt = next) }
        val notYet = answer(LiveAskAnswer.NotYet, next)
        assertEquals(notYet, ask("k1"))
        assertEquals(notYet, ask("k2"))
        restart()
        assertEquals(notYet, ask("k3"))
        assertEquals(listOf("k1"), asker.keys)

        scope.advanceTimeBy(7.minutes)
        asker.answer = { AskAnswer(AskOutcome.Granted(null)) }
        assertEquals(answer(LiveAskAnswer.Granted), ask("k4"))
        assertEquals(listOf("k1", "k4"), asker.keys)
    }

    @Test
    fun `a failure that may pass sends the same key again`() = hub {
        asker.answer = {
            AskAnswer(AskOutcome.Failed(QuotaErrorKind.Network), canSendAgain = true)
        }
        assertEquals(answer(LiveAskAnswer.Network), ask("k1"))
        asker.answer = { AskAnswer(AskOutcome.Failed(QuotaErrorKind.Parse)) }
        assertEquals(answer(LiveAskAnswer.Unknown), ask("k2"))
        ask("k3")
        assertEquals(listOf("k1", "k1", "k3"), asker.keys)
    }

    @Test
    fun `a late repeat gets the answer that another device got`() = hub {
        asker.answer = {
            AskAnswer(AskOutcome.Failed(QuotaErrorKind.Network), canSendAgain = true)
        }
        ask("k1")
        asker.answer = { AskAnswer(AskOutcome.Granted(null)) }
        ask("k2")
        restart()
        assertEquals(answer(LiveAskAnswer.Granted), ask("k1"))
        assertEquals(answer(LiveAskAnswer.Granted), ask("k2"))
        assertEquals(listOf("k1", "k1"), asker.keys)
    }

    @Test
    fun `an old request keeps its answer after a newer one`() = hub {
        ask("k1")
        asker.answer = { AskAnswer(AskOutcome.Failed(QuotaErrorKind.Parse)) }
        ask("k2")
        assertEquals(answer(LiveAskAnswer.Granted), ask("k1"))
        assertEquals(listOf("k1", "k2"), asker.keys)
    }

    @Test
    fun `an unclear request keeps its key when the provider does not look at it`() = hub {
        asker.answer = {
            AskAnswer(AskOutcome.Failed(QuotaErrorKind.Network), canSendAgain = true)
        }
        ask("k1")
        asker.answer = { AskAnswer(AskOutcome.Failed(QuotaErrorKind.Auth)) }
        assertEquals(answer(LiveAskAnswer.SignInAgain), ask("k2"))
        val next = START + 10.minutes
        asker.answer = { AskAnswer(AskOutcome.Throttled, nextAt = next) }
        assertEquals(answer(LiveAskAnswer.Throttled, next), ask("k3"))
        scope.advanceTimeBy(10.minutes)
        asker.answer = { AskAnswer(AskOutcome.Granted(null)) }
        ask("k4")
        assertEquals(List(4) { "k1" }, asker.keys)
    }

    @Test
    fun `a hub that stopped before the answer sends the same key again`() = hub {
        asker.answer = { awaitCancellation() }
        scope.launch { ask("k1") }
        scope.testScheduler.runCurrent()
        restart()
        asker.answer = { AskAnswer(AskOutcome.Granted(null)) }
        assertEquals(answer(LiveAskAnswer.Granted), ask("k2"))
        assertEquals(listOf("k1", "k1"), asker.keys)
    }

    @Test
    fun `two devices do not ask at the same time`() = hub {
        val answer = CompletableDeferred<Unit>()
        asker.answer = {
            answer.await()
            AskAnswer(AskOutcome.Granted(null))
        }
        val first = scope.async { ask("k1") }
        scope.testScheduler.runCurrent()
        assertEquals(AskReply.Busy, ask("k2"))
        val same = scope.async { ask("k1") }
        answer.complete(Unit)
        assertEquals(answer(LiveAskAnswer.Granted), first.await())
        assertEquals(first.await(), same.await())
        assertEquals(listOf("k1"), asker.keys)
    }

    @Test
    fun `only an account that can ask does it`() = hub {
        assertEquals(AskReply.Unknown, accounts.asks.ask("other", "k1"))
        accounts.repository.addAccount(Account("claude", Provider.Claude, "somebody"))
        assertEquals(answer(LiveAskAnswer.Unsupported), accounts.asks.ask("claude", "k1"))
        assertEquals(emptyList(), asker.keys)
    }

    private fun answer(answer: LiveAskAnswer, next: Instant? = null) =
        AskReply.Answer(LiveAsk(answer, next?.toEpochMilliseconds()))

    private fun hub(test: suspend Fixture.() -> Unit) = runTest {
        val database = HubDatabase.open(folder, UnconfinedTestDispatcher(testScheduler))
        val fixture = Fixture(this, database)
        try {
            fixture.addAccount()
            fixture.test()
        } finally {
            fixture.accounts.stop()
            database.close()
        }
    }

    private class Fixture(val scope: TestScope, private val database: HubDatabase) {
        val asker = FakeAsker()
        private val provider = FakeClaude(::now, Provider.ZAi)
        var accounts = open()

        private fun now(): Instant = START + scope.currentTime.milliseconds

        private fun open() =
            HubAccounts(
                database,
                SecretBox(ByteArray(MASTER_KEY_BYTES)),
                provider.access(ResetClients(emptyList(), emptyList(), listOf(asker))),
                MutableStateFlow(LiveSettings(syncMinutes = 15, keepLongHistory = true)),
                object : Clock {
                    override fun now(): Instant = this@Fixture.now()
                },
                UnconfinedTestDispatcher(scope.testScheduler),
            )

        suspend fun addAccount() {
            val credential = credential().copy(provider = Provider.ZAi)
            assertNotNull(accounts.tokens.save(credential, expectedRevision = null))
            accounts.repository.addAccount(Account(ACCOUNT, Provider.ZAi, "somebody@example.com"))
        }

        suspend fun restart() {
            accounts.stop()
            accounts = open()
        }

        suspend fun ask(key: String): AskReply = accounts.asks.ask(ACCOUNT, key)

        fun fetches(): Int = provider.fetches.size
    }

    private class FakeAsker : ResetAsker {
        override val provider = Provider.ZAi
        val keys = mutableListOf<String>()
        var answer: suspend () -> AskAnswer = { AskAnswer(AskOutcome.Granted(null)) }

        override suspend fun ask(credentials: ProviderCredentials): AskOutcome =
            error("The hub saves what the next request needs")

        override suspend fun askOnce(credentials: ProviderCredentials, key: String): AskAnswer {
            keys += key
            return answer()
        }
    }
}
