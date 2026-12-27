package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.NoResets
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetDeadline
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTarget
import dev.sebastiano.headroom.model.UsagePoint
import dev.sebastiano.headroom.model.WindowKind
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.launch
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runCurrent
import kotlinx.datetime.TimeZone

@OptIn(ExperimentalCoroutinesApi::class)
class AutoResetTest {
    private var now = Instant.parse("2026-12-24T12:00:00Z")
    private val soon = now + 20.minutes
    private val scope = TestScope()
    private val repository = SyncingRepository()
    private val provider = ScriptedResets()
    private val sources = Sources(repository, ResetEventLog.None, { now }, { TimeZone.UTC })
    private val redeem =
        HeadroomRedeem(
            sources,
            provider,
            ResetEventLog.None,
            scope,
            clock = { now },
        )
    private val automatic = HeadroomAutoResets(sources, redeem, scope) { now }

    /** Whose reset it is: only Codex can take the same attempt twice. */
    private var service = Provider.Codex

    init {
        repository.accounts.value = listOf(state(listOf(soon)))
        repository.onSync = { it }
    }

    private fun state(
        expiries: List<Instant>,
        used: Double = 40.0,
        fetchedAt: Instant = now - 30.minutes,
        readFailed: Boolean = false,
    ) =
        AccountState(
            Account("c", service, "sam@example.com"),
            QuotaSnapshot(
                provider = service,
                accountId = "c",
                planLabel = null,
                windows =
                    listOf(
                        QuotaWindow("w", "Weekly", WindowKind.Weekly, used, now + 2.days, 7.days),
                    ),
                fetchedAt = fetchedAt,
                resets =
                    ResetAvailability(
                        listOf(
                            ResetPool(
                                "p",
                                "Resets",
                                expiries.size,
                                ResetScope.of(WindowKind.Session, WindowKind.Weekly),
                                expiries,
                            ),
                        ),
                    ),
                resetsReadFailed = readFailed,
            ),
        )

    private class Run(val results: List<AutoResetUi>, val handled: List<String>)

    private fun run(lead: Int = 30, handled: List<String> = emptyList()): Run =
        run({ lead }, handled)

    private fun run(lead: () -> Int, handled: List<String> = emptyList()): Run {
        val results = mutableListOf<AutoResetUi>()
        var left: List<String>? = null
        scope.launch { left = automatic.useExpiring(lead, handled, results::add) }
        scope.advanceUntilIdle()
        return Run(results, checkNotNull(left))
    }

    private fun startOffered(): Boolean {
        var result: Boolean? = null
        scope.launch { result = redeem.startOffered("c") }
        scope.advanceUntilIdle()
        return checkNotNull(result)
    }

    private fun step(): RedeemUi {
        var step: RedeemUi = RedeemUi.Idle
        val watch = redeem.watch { step = it }
        scope.runCurrent()
        watch.cancel()
        return step
    }

    @Test
    fun `an expiring reset is used after a sync that still shows it`() {
        val run = run()

        assertEquals(listOf<String?>("c"), repository.syncs.take(1))
        assertEquals(1, provider.redeems.size)
        val used = run.results.single()
        assertEquals("success", used.outcome)
        assertEquals("c", used.accountId)
        assertEquals(listOf("Weekly"), used.givenBack.map { it.label })
        assertEquals(listOf(40.0), used.givenBack.map { it.percent })
        assertEquals(1, run.handled.size)
    }

    @Test
    fun `nothing happens before its time or when it is off`() {
        assertEquals(emptyList(), run(lead = 15).results)
        assertEquals(emptyList(), run(lead = 0).results)
        assertEquals(emptyList(), repository.syncs)
        assertEquals(0, provider.redeems.size)
    }

    /** Runs three minutes before the end, with a slow status call right before the send. */
    private fun isOverWhenSentWith(left: Duration): Boolean {
        now = soon - 3.minutes
        provider.onRedeem = { now = soon - left }
        run()
        return provider.overDeadline.single()
    }

    /** The owner's rule: a late request could use the next reset. */
    @Test
    fun `an automatic reset is never sent with less than a minute left`() {
        assertTrue(isOverWhenSentWith(left = 59.seconds))
    }

    @Test
    fun `an automatic reset can be sent with a minute left`() {
        assertFalse(isOverWhenSentWith(left = 60.seconds))
    }

    @Test
    fun `a reset that the user starts has no deadline`() {
        repository.accounts.value = listOf(state(listOf(now + 10.seconds), used = 100.0))
        assertTrue(startOffered())
        redeem.confirm()
        scope.advanceUntilIdle()

        assertEquals(listOf(false), provider.overDeadline)
    }

    @Test
    fun `a reset that the sync no longer shows is not replaced by the next one`() {
        repository.accounts.value = listOf(state(listOf(soon, soon + 5.minutes)))
        repository.onSync = { state(listOf(soon + 5.minutes), fetchedAt = now) }

        assertEquals(emptyList(), run().results)
        assertEquals(0, provider.redeems.size)
    }

    @Test
    fun `without a fresh list of resets nothing is used and it is tried again`() {
        repository.syncWorks = false
        val offline = run()
        repository.syncWorks = true
        repository.onSync = { state(listOf(soon), readFailed = true) }
        val unread = run()

        for (run in listOf(offline, unread)) {
            assertEquals("notSynced", run.results.single().outcome)
            assertEquals(emptyList(), run.handled)
        }
        assertEquals(0, provider.redeems.size)
    }

    @Test
    fun `a try that used nothing is followed by a new one`() {
        provider.outcomes += RedeemOutcome.Failed(QuotaErrorKind.Network)
        provider.outcomes += RedeemOutcome.Success(resetsLeft = 0)

        val first = run()
        now += 1.minutes
        val second = run(handled = first.handled)

        assertEquals(emptyList(), first.handled)
        assertEquals("success", second.results.single().outcome)
        assertEquals(2, provider.redeems.toSet().size)
    }

    private fun use(service: Provider) {
        this.service = service
        repository.accounts.value = listOf(state(listOf(soon)))
    }

    @Test
    fun `a Codex answer that got lost is asked for again with the same key`() {
        provider.outcomes += List(2) { RedeemOutcome.Unconfirmed }
        provider.outcomes += RedeemOutcome.Success(resetsLeft = 0, replayed = true)

        val first = run()
        val second = run(handled = first.handled)

        assertEquals("unconfirmed", first.results.single().outcome)
        assertTrue(first.results.single().isTriedAgain)
        assertEquals("success", second.results.single().outcome)
        assertEquals(3, provider.redeems.size)
        assertEquals(1, provider.redeems.toSet().size)
    }

    /** The reset worked, so it is gone from the list, and the limits are full again. */
    @Test
    fun `a lost Codex answer is still asked for when the list no longer shows the reset`() {
        provider.outcomes += List(2) { RedeemOutcome.Unconfirmed }
        provider.outcomes += RedeemOutcome.Success(resetsLeft = 0, replayed = true)
        val first = run()
        repository.accounts.value = listOf(state(emptyList(), used = 0.0))
        now += 1.minutes

        val second = run(handled = first.handled)

        assertEquals("success", second.results.single().outcome)
        assertEquals(first.results.single().key, second.results.single().key)
        assertEquals(1, provider.redeems.toSet().size)
        assertEquals(emptyList(), run(handled = second.handled).results)
    }

    @Test
    fun `a reset that leaves the list during the sync is still asked for`() {
        provider.outcomes += List(2) { RedeemOutcome.Unconfirmed }
        val first = run()
        repository.onSync = { state(emptyList(), used = 0.0) }

        assertEquals("success", run(handled = first.handled).results.single().outcome)
        assertEquals(1, provider.redeems.toSet().size)
    }

    @Test
    fun `an attempt whose reset left the list is not sent when it must not be`() {
        repository.accounts.value = listOf(state(emptyList(), used = 0.0))
        // The user started it.
        provider.open = openAttempt(soon)
        assertEquals(emptyList(), run().results)

        // Automatic use is off.
        provider.open = openAttempt(soon).copy(isAutomatic = true)
        assertEquals(emptyList(), run(lead = 0).results)

        // The user has the sheet open.
        redeem.start("c", askForMore = false)
        scope.runCurrent()
        assertEquals("busy", run().results.single().outcome)
        assertEquals(0, provider.redeems.size)
        redeem.close()

        // Too late: the server could take it for the next reset.
        now = soon - 30.seconds
        run()
        assertEquals(listOf(true), provider.overDeadline)
    }

    @Test
    fun `an answer that got lost is checked and never sent again`() {
        use(Provider.Claude)
        provider.outcomes += RedeemOutcome.Unconfirmed

        val first = run()
        val second = run(handled = first.handled)

        assertEquals("unconfirmed", first.results.single().outcome)
        assertEquals(1, provider.checks)
        assertEquals(1, provider.redeems.size)
        assertEquals(emptyList(), second.results)
    }

    private fun openAttempt(expiresAt: Instant?) =
        ResetAttempt("c", "p", "open", now - 1.minutes, ResetTarget("credit", expiresAt))

    @Test
    fun `an attempt left over from a crash is checked and never sent again`() {
        use(Provider.Claude)
        provider.open = openAttempt(soon)
        provider.checkAnswer = RedeemOutcome.Success(resetsLeft = 0, replayed = true)

        assertEquals("success", run().results.single().outcome)
        assertEquals(listOf("open"), provider.checkedKeys)
        assertEquals(0, provider.redeems.size)
    }

    @Test
    fun `an earlier attempt that nobody can settle blocks the next reset`() {
        listOf(openAttempt(soon + 2.days), openAttempt(null)).forEach { open ->
            provider.open = open

            val run = run()

            assertEquals("blocked", run.results.single().outcome)
            assertTrue(run.results.single().isTriedAgain)
            assertEquals(emptyList(), run.handled)
        }
        assertEquals(0, provider.redeems.size)
        // The user gave up on it, so the reset can be used.
        provider.open = null
        assertEquals("success", run().results.single().outcome)
    }

    @Test
    fun `an earlier attempt that turns out to have worked delays the next reset`() {
        provider.open = openAttempt(soon + 2.days)
        provider.checkAnswer = RedeemOutcome.Success(resetsLeft = 1, replayed = true)

        assertEquals("waiting", run().results.single().outcome)
        assertEquals(emptyList(), run().results)
        now += 4.minutes
        assertEquals("success", run().results.single().outcome)
        assertEquals(1, provider.redeems.size)
    }

    @Test
    fun `only the reset that is about to expire may be used`() {
        run()

        assertEquals(listOf<Instant?>(soon), provider.allowedExpiries)
    }

    @Test
    fun `it stays out of the way while the user is using a reset`() {
        redeem.start("c", askForMore = false)
        scope.runCurrent()

        val run = run()
        assertEquals("busy", run.results.single().outcome)
        assertTrue(run.results.single().isTriedAgain)
        assertEquals(0, provider.redeems.size)
    }

    @Test
    fun `a reset that another account has open does not stop it`() {
        val other = state(listOf(soon + 2.days))
        repository.accounts.value += other.copy(account = other.account.copy(id = "other"))
        redeem.start("other", askForMore = false)
        scope.runCurrent()

        assertEquals("success", run().results.single().outcome)
        // The sheet that was open can still be closed.
        redeem.close()
        assertEquals(RedeemUi.Idle, step())
    }

    @Test
    fun `turning it off stops a run that is on its way`() {
        var lead = 30
        repository.onSync = { it.also { lead = 0 } }
        assertEquals(emptyList(), run({ lead }).results)
        assertEquals(0, provider.redeems.size)
    }

    @Test
    fun `a second reset waits until the first one shows in the numbers`() {
        val first = state(listOf(soon))
        val snapshot = first.snapshot!!
        val pool = snapshot.resets!!.pools.single()
        val both = ResetAvailability(listOf(pool, pool.copy(id = "other")))
        repository.accounts.value = listOf(first.copy(snapshot = snapshot.copy(resets = both)))
        val used = run()
        now += 1.minutes
        val tooSoon = run(handled = used.handled)
        now += 3.minutes
        val later = run(handled = tooSoon.handled)

        assertEquals(emptyList(), tooSoon.results)
        assertEquals("success", later.results.single().outcome)
        assertEquals(2, provider.redeems.toSet().size)
    }

    @Test
    fun `a sign-in that the provider refused is tried again after it is renewed`() {
        provider.outcomes += RedeemOutcome.SignInAgain

        val refused = run()
        assertEquals("signInAgain", refused.results.single().outcome)
        now += 1.minutes
        assertEquals("success", run(handled = refused.handled).results.single().outcome)
    }

    @Test
    fun `a reset keeps its key when its expiry moves a little`() {
        repository.syncWorks = false
        val first = run().results.single().key
        repository.accounts.value = listOf(state(listOf(soon + 700.milliseconds)))

        assertEquals(first, run().results.single().key)
    }

    @Test
    fun `a signed-out account is reported and nothing is sent`() {
        repository.accounts.value =
            listOf(state(listOf(soon)).copy(lastError = QuotaErrorKind.Auth))

        val run = run()
        assertEquals("signInAgain", run.results.single().outcome)
        assertEquals(emptyList(), run.handled)
        assertEquals(0, provider.redeems.size)
    }

    @Test
    fun `it waits as long as the provider asks unless that is too long`() {
        provider.outcomes += RedeemOutcome.RateLimited(now + 5.minutes)
        provider.outcomes += RedeemOutcome.RateLimited(now + 90.minutes)

        assertTrue(run().results.single().isTriedAgain)
        now += 1.minutes
        assertEquals(listOf("waiting"), run().results.map { it.outcome })
        assertEquals(1, provider.redeems.size)
        now += 5.minutes
        val last = run()
        assertEquals(false, last.results.single().isTriedAgain)
        assertEquals(1, last.handled.size)
        assertEquals(2, provider.redeems.size)
    }

    @Test
    fun `the user cannot start another reset while one is being used`() {
        provider.gate = CompletableDeferred()
        scope.launch { automatic.useExpiring({ 30 }, emptyList()) {} }
        scope.runCurrent()

        assertEquals("c", automatic.accountId)
        redeem.start("c", askForMore = false)
        scope.runCurrent()
        redeem.confirm()
        provider.gate?.complete(Unit)
        scope.advanceUntilIdle()

        assertEquals(1, provider.redeems.size)
        assertEquals(null, automatic.accountId)
    }

    @Test
    fun `an offer leads to its confirmation when it still holds after a sync`() {
        repository.accounts.value = listOf(state(listOf(soon), used = 100.0))

        assertTrue(startOffered())
        assertEquals("p", (step() as RedeemUi.Confirm).pool.id)
        assertEquals(1, repository.syncs.size)
        assertEquals(0, provider.redeems.size)
    }

    @Test
    fun `an offer that no longer holds leads to no confirmation`() {
        repository.accounts.value = listOf(state(listOf(soon), used = 100.0))
        repository.onSync = { state(listOf(soon), used = 3.0) }
        assertEquals(false, startOffered())

        repository.accounts.value = listOf(state(listOf(soon), used = 100.0))
        repository.syncWorks = false
        assertEquals(false, startOffered())
        assertEquals(RedeemUi.Idle, step())
    }

    @Test
    fun `only a Claude confirmation says that the weekly day stays`() {
        listOf(Provider.Claude to true, Provider.Codex to false).forEach { (provider, stays) ->
            val state = state(listOf(soon))
            repository.accounts.value =
                listOf(state.copy(account = state.account.copy(provider = provider)))
            redeem.start("c", askForMore = false)
            scope.runCurrent()

            assertEquals(stays, (step() as RedeemUi.Confirm).keepsWeeklyDay, "$provider")
            redeem.close()
        }
    }

    private inner class SyncingRepository : AccountsRepository {
        override val accounts = MutableStateFlow(emptyList<AccountState>())
        val syncs = mutableListOf<String?>()
        var syncWorks = true
        var onSync: (AccountState) -> AccountState = { it }

        override suspend fun current(): List<AccountState> = accounts.value

        override suspend fun refresh(accountId: String?) {
            syncs += accountId
            if (!syncWorks) return
            accounts.value =
                accounts.value.map(onSync).map {
                    it.copy(snapshot = it.snapshot!!.copy(fetchedAt = now))
                }
        }

        override fun history(accountId: String, windowId: String): Flow<List<UsagePoint>> =
            flowOf(emptyList())

        override suspend fun addAccount(account: Account) = Unit

        override suspend fun storeSnapshot(snapshot: QuotaSnapshot) = Unit

        override suspend fun removeAccount(accountId: String) = Unit

        override suspend fun renameAccount(accountId: String, nickname: String?) = Unit

        override suspend fun relabelAccount(accountId: String, label: String) = Unit

        override suspend fun reorderAccounts(orderedIds: List<String>) = Unit
    }

    /** Answers with [outcomes] in turn, and then with a success. */
    private class ScriptedResets : ResetProvider by NoResets {
        val redeems = mutableListOf<ResetAttemptKey>()
        val outcomes = mutableListOf<RedeemOutcome>()
        val overDeadline = mutableListOf<Boolean>()
        var onRedeem: () -> Unit = {}
        val checkedKeys = mutableListOf<String>()
        val checks: Int
            get() = checkedKeys.size

        val allowedExpiries = mutableListOf<Instant?>()
        var checkAnswer: RedeemOutcome = RedeemOutcome.Unconfirmed
        var open: ResetAttempt? = null
        var gate: CompletableDeferred<Unit>? = null

        override fun openAttempt(account: Account): ResetAttempt? = open

        override suspend fun redeem(
            account: Account,
            poolId: String,
            attemptKey: ResetAttemptKey,
        ): RedeemOutcome {
            redeems += attemptKey
            onRedeem()
            overDeadline += ResetDeadline.isOver()
            allowedExpiries += ResetDeadline.onlyResetExpiringAt()
            gate?.await()
            val outcome = outcomes.removeFirstOrNull() ?: RedeemOutcome.Success(resetsLeft = 0)
            val target = ResetTarget("credit", ResetDeadline.onlyResetExpiringAt())
            open =
                ResetAttempt(account.id, poolId, attemptKey.value, Instant.DISTANT_PAST, target)
                    .copy(isAutomatic = target.expiresAt != null)
                    .takeIf { outcome == RedeemOutcome.Unconfirmed }
            return outcome
        }

        override suspend fun check(
            account: Account,
            poolId: String,
            attemptKey: ResetAttemptKey,
        ): RedeemOutcome {
            checkedKeys += attemptKey.value
            if (checkAnswer is RedeemOutcome.Success) open = null
            return checkAnswer
        }
    }
}
