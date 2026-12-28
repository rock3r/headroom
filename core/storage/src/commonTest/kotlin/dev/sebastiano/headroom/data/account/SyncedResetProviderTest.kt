package dev.sebastiano.headroom.data.account

import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.CredentialProvider
import dev.sebastiano.headroom.auth.InMemoryTokenStore
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAttemptState
import dev.sebastiano.headroom.model.ResetAttemptStore
import dev.sebastiano.headroom.model.ResetAttempts
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetDeadline
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTarget
import dev.sebastiano.headroom.model.WindowKind
import dev.sebastiano.headroom.quota.AskAnswer
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.QuotaFetchers
import dev.sebastiano.headroom.quota.ResetAsker
import dev.sebastiano.headroom.quota.ResetClients
import dev.sebastiano.headroom.quota.ResetLog
import dev.sebastiano.headroom.quota.ResetPreparation
import dev.sebastiano.headroom.quota.ResetRedeemer
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext

class SyncedResetProviderTest {
    private val now = Instant.parse("2026-09-27T12:32:00Z")
    private val store = InMemoryTokenStore()
    private val codex = Account("c1", Provider.Codex, "me")
    private val claude = Account("a1", Provider.Claude, "me")
    private val pool = ResetPool("codex", "Usage limit reset", 2, ResetScope.of(WindowKind.Weekly))
    private val lines = mutableListOf<String>()
    private val log =
        object : ResetLog {
            override fun debug(message: String) {
                lines += message
            }

            override fun warn(message: String) {
                lines += message
            }
        }

    private data class Sent(
        val credentials: ProviderCredentials,
        val target: ResetTarget,
        val key: String,
    )

    private inner class RecordingRedeemer(override val provider: Provider) : ResetRedeemer {
        val calls = mutableListOf<Sent>()
        val checks = mutableListOf<Sent>()
        val prepared = mutableListOf<String>()
        var next: ResetPreparation = ResetPreparation.Ready(ResetTarget("next", expiry, 2))
        val answers = mutableListOf<RedeemOutcome>()
        var checkAnswer: RedeemOutcome = RedeemOutcome.Success(resetsLeft = 0, replayed = true)
        var onSend: suspend () -> Unit = {}

        override suspend fun prepare(
            credentials: ProviderCredentials,
            poolId: String,
            attemptKey: String,
        ): ResetPreparation {
            prepared += poolId
            return next
        }

        override suspend fun send(
            credentials: ProviderCredentials,
            target: ResetTarget,
            attemptKey: String,
        ): RedeemOutcome {
            calls += Sent(credentials, target, attemptKey)
            onSend()
            return answers.removeFirstOrNull() ?: RedeemOutcome.Success(resetsLeft = 1)
        }

        override suspend fun check(
            credentials: ProviderCredentials,
            target: ResetTarget,
            attemptKey: String,
        ): RedeemOutcome {
            checks += Sent(credentials, target, attemptKey)
            return checkAnswer
        }
    }

    private val expiry = now + 5.days

    private class FakeStore : ResetAttemptStore {
        var saved = emptyList<ResetAttempt>()
        var works = true

        override fun load(): List<ResetAttempt> = saved

        override fun save(attempts: List<ResetAttempt>): Boolean {
            if (works) saved = attempts
            return works
        }
    }

    private val attemptStore = FakeStore()

    private class RecordingAsker(override val provider: Provider) : ResetAsker {
        val calls = mutableListOf<ProviderCredentials>()

        override suspend fun ask(credentials: ProviderCredentials): AskOutcome {
            calls += credentials
            return AskOutcome.Granted(poolId = null)
        }

        override suspend fun askOnce(credentials: ProviderCredentials, key: String): AskAnswer =
            AskAnswer(ask(credentials))
    }

    private val codexRedeemer = RecordingRedeemer(Provider.Codex)
    private val claudeRedeemer = RecordingRedeemer(Provider.Claude)
    private val zAiRedeemer = RecordingRedeemer(Provider.ZAi)
    private val zAiAsker = RecordingAsker(Provider.ZAi)
    private val zAi = Account("z1", Provider.ZAi, "me")

    private val states: List<AccountState> =
        listOf(
            AccountState(
                codex,
                QuotaSnapshot(
                    Provider.Codex,
                    "c1",
                    null,
                    emptyList(),
                    now,
                    resets = ResetAvailability(listOf(pool)),
                ),
            ),
            AccountState(claude, null),
        )

    private val provider = newProvider()

    /** A provider as after a restart: it only knows what was saved. */
    private fun newProvider() =
        SyncedResetProvider(
            accounts = { states },
            fetcher =
                AccountQuotaFetcher(
                    CredentialProvider(store, emptyMap()),
                    QuotaFetchers(emptyList()),
                ),
            clients =
                ResetClients(
                    emptyList(),
                    listOf(codexRedeemer, claudeRedeemer, zAiRedeemer),
                    listOf(zAiAsker),
                ),
            attempts = ResetAttempts({ now }, attemptStore),
            clock = { now },
            log = log,
        )

    private suspend fun signIn(account: Account, expiresAt: Instant? = null) {
        store.save(
            StoredCredential(
                account.provider,
                account.id,
                CredentialKind.OAuth,
                "secret-token",
                null,
                expiresAt,
            ),
            expectedRevision = null,
        )
    }

    @Test
    fun `the resets come from the last sync`() = runTest {
        assertEquals(ResetAvailability(listOf(pool)), provider.availability(codex))
        assertNull(provider.availability(claude))
    }

    @Test
    fun `a Codex redeem uses the account's credential and the attempt key`() = runTest {
        signIn(codex)

        val outcome = provider.redeem(codex, "codex", ResetAttemptKey("key-1"))

        assertEquals(RedeemOutcome.Success(resetsLeft = 1), outcome)
        val sent = codexRedeemer.calls.single()
        assertEquals("secret-token", sent.credentials.accessToken)
        assertEquals("next", sent.target.id)
        assertEquals("key-1", sent.key)
        assertEquals(listOf("codex"), codexRedeemer.prepared)
    }

    @Test
    fun `a Claude redeem uses the account's credential and the grant`() = runTest {
        signIn(claude)

        val outcome = provider.redeem(claude, "grant", ResetAttemptKey("key-1"))

        assertEquals(RedeemOutcome.Success(resetsLeft = 1), outcome)
        assertEquals("secret-token", claudeRedeemer.calls.single().credentials.accessToken)
        assertEquals(listOf("grant"), claudeRedeemer.prepared)
    }

    private suspend fun redeem(
        account: Account,
        key: String = "key-1",
        provider: SyncedResetProvider = this.provider,
    ) = provider.redeem(account, "pool", ResetAttemptKey(key))

    @Test
    fun `the attempt and its reset are saved before the reset is sent`() = runTest {
        signIn(codex)
        var savedAtSend = emptyList<ResetAttempt>()
        codexRedeemer.onSend = { savedAtSend = attemptStore.saved }

        redeem(codex)

        val target = ResetTarget("next", expiry, 2)
        val attempt = ResetAttempt("c1", "pool", "key-1", now, target)
        assertEquals(listOf(attempt), savedAtSend)
        assertEquals(ResetAttemptState.Used, attemptStore.saved.single().state)
        assertNull(provider.openAttempt(codex))
    }

    @Test
    fun `an attempt that cannot be saved is never sent`() = runTest {
        signIn(codex)
        attemptStore.works = false

        assertEquals(RedeemOutcome.Failed(QuotaErrorKind.Unknown), redeem(codex))
        assertTrue(codexRedeemer.calls.isEmpty())
    }

    @Test
    fun `a clear no frees the account`() = runTest {
        signIn(codex)
        codexRedeemer.answers += RedeemOutcome.NothingToReset

        assertEquals(RedeemOutcome.NothingToReset, redeem(codex))
        assertEquals(emptyList(), attemptStore.saved)
        assertEquals(RedeemOutcome.Success(1), redeem(codex, "key-2"))
    }

    @Test
    fun `nothing to choose sends nothing and saves nothing`() = runTest {
        signIn(codex)
        codexRedeemer.next = ResetPreparation.Stopped(RedeemOutcome.NoCredit)

        assertEquals(RedeemOutcome.NoCredit, redeem(codex))
        assertTrue(codexRedeemer.calls.isEmpty() && attemptStore.saved.isEmpty())
    }

    @Test
    fun `an unconfirmed attempt blocks another reset even after a restart`() = runTest {
        signIn(claude)
        claudeRedeemer.answers += RedeemOutcome.Unconfirmed
        redeem(claude)

        assertEquals(RedeemOutcome.Unconfirmed, redeem(claude, "key-2", newProvider()))
        assertEquals("key-1", newProvider().openAttempt(claude)?.key)
        assertEquals(1, claudeRedeemer.calls.size)
    }

    @Test
    fun `Codex sends an unconfirmed attempt again for the same reset`() = runTest {
        signIn(codex)
        codexRedeemer.answers += RedeemOutcome.Unconfirmed
        redeem(codex)
        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("another", expiry, 1))

        assertEquals(RedeemOutcome.Success(1), redeem(codex, provider = newProvider()))
        assertEquals(listOf("next", "next"), codexRedeemer.calls.map { it.target.id })
        assertEquals(ResetAttemptState.Used, attemptStore.saved.single().state)
    }

    @Test
    fun `the others never send an unconfirmed attempt again`() = runTest {
        listOf(claude to claudeRedeemer, zAi to zAiRedeemer).forEach { (account, redeemer) ->
            signIn(account)
            redeemer.answers += RedeemOutcome.Unconfirmed
            redeem(account, "key-${account.id}")

            assertEquals(RedeemOutcome.Unconfirmed, redeem(account, "key-${account.id}"))
            assertEquals(1, redeemer.calls.size)
        }
    }

    @Test
    fun `a no to the second try says nothing about the first one`() = runTest {
        signIn(codex)
        val noes =
            listOf(
                RedeemOutcome.NoCredit,
                RedeemOutcome.Failed(QuotaErrorKind.Unknown),
                RedeemOutcome.RateLimited(null),
            )
        codexRedeemer.answers += listOf(RedeemOutcome.Unconfirmed) + noes
        redeem(codex)

        noes.forEach { assertEquals(RedeemOutcome.Unconfirmed, redeem(codex), "$it") }
        assertEquals("key-1", provider.openAttempt(codex)?.key)
    }

    @Test
    fun `a refused sign-in on the second try is said but keeps the attempt open`() = runTest {
        signIn(codex)
        codexRedeemer.answers += listOf(RedeemOutcome.Unconfirmed, RedeemOutcome.SignInAgain)
        redeem(codex)

        assertEquals(RedeemOutcome.SignInAgain, redeem(codex))
        assertEquals("key-1", provider.openAttempt(codex)?.key)
    }

    @Test
    fun `a closed attempt frees the account`() = runTest {
        signIn(claude)
        claudeRedeemer.answers += RedeemOutcome.Unconfirmed
        redeem(claude)

        provider.closeAttempt(claude, ResetAttemptKey("key-1"))

        assertNull(provider.openAttempt(claude))
        assertEquals(RedeemOutcome.Success(1), redeem(claude, "key-2"))
    }

    @Test
    fun `an account uses one reset at a time`() = runTest {
        signIn(codex)
        val answer = CompletableDeferred<Unit>()
        codexRedeemer.onSend = { answer.await() }
        val first = async { redeem(codex) }
        runCurrent()

        assertEquals(RedeemOutcome.Cooldown, redeem(codex, "key-2"))
        answer.complete(Unit)
        assertEquals(RedeemOutcome.Success(1), first.await())
        assertEquals(1, codexRedeemer.calls.size)
    }

    private suspend fun redeemOnly(expiresAt: Instant, key: String) =
        withContext(ResetDeadline(expiresAt, resetExpiresAt = expiresAt) { now }) {
            redeem(codex, key)
        }

    @Test
    fun `a reset used by itself is only the one that is about to expire`() = runTest {
        signIn(codex)

        assertEquals(RedeemOutcome.NoCredit, redeemOnly(expiry - 1.days, "key-1"))
        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("no-date", null, 1))
        assertEquals(RedeemOutcome.NoCredit, redeemOnly(expiry, "key-2"))
        assertTrue(codexRedeemer.calls.isEmpty())

        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("next", expiry + 2.seconds, 1))
        assertEquals(RedeemOutcome.Success(1), redeemOnly(expiry, "key-3"))
    }

    @Test
    fun `a reset that may be spent is never used by itself again`() = runTest {
        signIn(codex)
        codexRedeemer.answers += RedeemOutcome.Unconfirmed
        redeem(codex)
        provider.closeAttempt(codex, ResetAttemptKey("key-1"))

        assertEquals(RedeemOutcome.NoCredit, redeemOnly(expiry, "key-2"))
        assertEquals(1, codexRedeemer.calls.size)
    }

    /** Claude names the grant, so its resets share an id and an expiry. */
    @Test
    fun `a reset the user used does not stop the others that expire with it`() = runTest {
        signIn(codex)
        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("grant", expiry, 3))
        redeem(codex)

        // The list does not show the use yet, so this could be the same reset.
        assertEquals(RedeemOutcome.NoCredit, redeemOnly(expiry, "key-2"))
        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("grant", expiry, 2))
        assertEquals(RedeemOutcome.Success(1), redeemOnly(expiry, "key-3"))
        // Headroom itself uses only one of those that expire together.
        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("grant", expiry, 1))
        assertEquals(RedeemOutcome.NoCredit, redeemOnly(expiry, "key-4"))
        assertEquals(listOf(false, true), attemptStore.saved.map { it.isAutomatic })
    }

    @Test
    fun `another credit than the one the user used can be used by itself`() = runTest {
        signIn(codex)
        redeem(codex)
        // A new credit came in too, so the count alone does not show the use.
        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("another", expiry, 2))

        assertEquals(RedeemOutcome.Success(1), redeemOnly(expiry, "key-2"))
    }

    @Test
    fun `an attempt the user gave up on may still be running until the count drops`() = runTest {
        signIn(codex)
        codexRedeemer.answers += RedeemOutcome.Unconfirmed
        redeem(codex)
        provider.closeAttempt(codex, ResetAttemptKey("key-1"))
        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("another", expiry, 2))
        assertEquals(RedeemOutcome.NoCredit, redeemOnly(expiry, "key-2"))

        codexRedeemer.next = ResetPreparation.Ready(ResetTarget("another", expiry, 1))
        assertEquals(RedeemOutcome.Success(1), redeemOnly(expiry, "key-3"))
    }

    @Test
    fun `a check reads what an unconfirmed attempt did and settles it`() = runTest {
        signIn(claude)
        claudeRedeemer.answers += RedeemOutcome.Unconfirmed
        redeem(claude)

        val outcome = newProvider().check(claude, "pool", ResetAttemptKey("key-1"))

        assertEquals(RedeemOutcome.Success(resetsLeft = 0, replayed = true), outcome)
        val check = claudeRedeemer.checks.single()
        assertEquals("key-1" to "next", check.key to check.target.id)
        assertEquals(1, claudeRedeemer.calls.size)
        assertNull(newProvider().openAttempt(claude))
    }

    @Test
    fun `a check that finds nothing keeps the attempt open`() = runTest {
        signIn(claude)
        claudeRedeemer.answers += RedeemOutcome.Unconfirmed
        claudeRedeemer.checkAnswer = RedeemOutcome.Unconfirmed
        redeem(claude)

        assertEquals(
            RedeemOutcome.Unconfirmed,
            provider.check(claude, "pool", ResetAttemptKey("key-1")),
        )
        assertEquals("key-1", provider.openAttempt(claude)?.key)
    }

    @Test
    fun `a check without a working sign-in or an attempt stays unconfirmed`() = runTest {
        val key = ResetAttemptKey("key-1")
        assertEquals(RedeemOutcome.Unconfirmed, provider.check(claude, "grant", key))
        signIn(claude)
        assertEquals(RedeemOutcome.Unconfirmed, provider.check(claude, "grant", key))
        assertTrue(claudeRedeemer.checks.isEmpty())
    }

    @Test
    fun `an account with no working sign-in is asked to sign in again`() = runTest {
        assertEquals(
            RedeemOutcome.SignInAgain,
            provider.redeem(codex, "codex", ResetAttemptKey("key-1")),
        )
        signIn(codex, expiresAt = now - 1.seconds)
        assertEquals(
            RedeemOutcome.SignInAgain,
            provider.redeem(codex, "codex", ResetAttemptKey("key-2")),
        )
        assertTrue(codexRedeemer.calls.isEmpty())
    }

    @Test
    fun `logs the attempt with a hashed account id and never the token`() = runTest {
        signIn(codex)

        provider.redeem(codex, "codex", ResetAttemptKey("key-1"))

        val line = lines.single()
        assertTrue("key-1" in line && "codex" in line && "Success" in line, line)
        assertTrue(lines.none { "secret-token" in it || " c1 " in it || "=c1" in it })
    }

    @Test
    fun `a Z_AI redeem uses the account's credential and the pool`() = runTest {
        signIn(zAi)

        assertEquals(
            RedeemOutcome.Success(resetsLeft = 1),
            provider.redeem(zAi, "five_hour", ResetAttemptKey("key-2")),
        )
        assertEquals(listOf("five_hour"), zAiRedeemer.prepared)
    }

    @Test
    fun `asking for a Z_AI reset card uses the account's credential`() = runTest {
        signIn(zAi)

        assertEquals(AskOutcome.Granted(poolId = null), provider.askForMore(zAi))
        assertEquals("secret-token", zAiAsker.calls.single().accessToken)
    }

    @Test
    fun `providers without an asker cannot ask`() = runTest {
        signIn(codex)
        assertEquals(AskOutcome.Unsupported, provider.askForMore(codex))
    }

    @Test
    fun `asking without a working sign-in fails for the sign-in`() = runTest {
        assertEquals(AskOutcome.Failed(QuotaErrorKind.Auth), provider.askForMore(zAi))
    }

    @Test
    fun `the resets are read from committed storage so a sync that just ended shows`() = runTest {
        var committed = emptyList<AccountState>()
        val fromStorage =
            SyncedResetProvider(
                // Like QuotaRepository.current(): a suspending read of what the sync stored.
                accounts = {
                    kotlinx.coroutines.yield()
                    committed
                },
                fetcher =
                    AccountQuotaFetcher(
                        CredentialProvider(store, emptyMap()),
                        QuotaFetchers(emptyList()),
                    ),
                clients = ResetClients(emptyList(), emptyList()),
                attempts = ResetAttempts(),
            )
        assertNull(fromStorage.availability(codex))

        committed = states

        assertEquals(ResetAvailability(listOf(pool)), fromStorage.availability(codex))
    }
}
