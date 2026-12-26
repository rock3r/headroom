package dev.sebastiano.headroom.model

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Instant
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

class RedeemSessionTest {
    private val account = Account("zai", Provider.ZAi, "sam")
    private val fiveHour =
        ResetPool("five_hour", "5-hour limit", 2, ResetScope.of(WindowKind.Session), listOf(SOON))
    private val week = ResetPool("week", "Weekly limit", 1, ResetScope.of(WindowKind.Weekly))

    @Test
    fun `one pool with resets starts at the confirmation`() {
        val session = session(ResetAvailability(listOf(fiveHour, week.copy(available = 0))))
        assertEquals(RedeemStep.Confirm(fiveHour, canGoBack = false), session.step.value)
    }

    @Test
    fun `two pools with resets start with the choice and back returns to it`() {
        val session = session(ResetAvailability(listOf(fiveHour, week)))
        assertEquals(RedeemStep.ChoosePool(listOf(fiveHour, week)), session.step.value)

        session.choose("week")
        assertEquals(RedeemStep.Confirm(week, canGoBack = true), session.step.value)

        session.back()
        assertIs<RedeemStep.ChoosePool>(session.step.value)
    }

    @Test
    fun `a missing sign-in comes first`() {
        val session = session(ResetAvailability(emptyList(), requiresSignIn = true))
        assertEquals(RedeemStep.SignInRequired, session.step.value)
    }

    @Test
    fun `confirming redeems the chosen pool with a fresh key`() = runTest {
        val provider = ScriptedProvider(RedeemOutcome.Success(resetsLeft = 1))
        val session = session(ResetAvailability(listOf(fiveHour)), provider, keys("a"))

        session.confirm()

        assertEquals(RedeemStep.Finished(fiveHour, RedeemOutcome.Success(1)), session.step.value)
        assertEquals(listOf("five_hour" to "a"), provider.redeems)
    }

    @Test
    fun `trying again after a failure that used nothing is a new attempt`() = runTest {
        val provider =
            ScriptedProvider(
                RedeemOutcome.Failed(QuotaErrorKind.Network),
                RedeemOutcome.Success(resetsLeft = 1),
            )
        val session = session(ResetAvailability(listOf(fiveHour)), provider, keys("a", "b"))

        session.confirm()
        assertEquals(
            RedeemStep.Finished(fiveHour, RedeemOutcome.Failed(QuotaErrorKind.Network)),
            session.step.value,
        )
        session.tryAgain()

        assertEquals(listOf("five_hour" to "a", "five_hour" to "b"), provider.redeems)
        assertEquals(RedeemStep.Finished(fiveHour, RedeemOutcome.Success(1)), session.step.value)
    }

    @Test
    fun `the step shows resetting and the session is busy until the provider answers`() = runTest {
        val answer = CompletableDeferred<RedeemOutcome>()
        val provider = ScriptedProvider(gate = answer)
        val session = session(ResetAvailability(listOf(fiveHour)), provider)

        val redeem = async { session.confirm() }
        runCurrent()
        assertEquals(RedeemStep.Resetting(fiveHour), session.step.value)
        assertTrue(session.busy)

        answer.complete(RedeemOutcome.NothingToReset)
        redeem.await()
        assertFalse(session.busy)
        assertEquals(
            RedeemStep.Finished(fiveHour, RedeemOutcome.NothingToReset),
            session.step.value,
        )
    }

    @Test
    fun `asking for a card shows the answer`() = runTest {
        val provider = ScriptedProvider(ask = AskOutcome.NotYet(SOON))
        val availability = ResetAvailability(emptyList(), canAskForMore = true)
        val session = session(availability, provider, intent = RedeemIntent.AskForMore)
        assertEquals(RedeemStep.Asking, session.step.value)

        session.start()

        assertEquals(RedeemStep.Answered(AskOutcome.NotYet(SOON)), session.step.value)
    }

    @Test
    fun `a granted card can be used at once from the new availability`() = runTest {
        val provider =
            ScriptedProvider(ask = AskOutcome.Granted("week")).apply {
                next = ResetAvailability(listOf(week), canAskForMore = true)
            }
        val session =
            session(
                ResetAvailability(emptyList(), canAskForMore = true),
                provider,
                intent = RedeemIntent.AskForMore,
            )
        session.start()

        session.useNow()

        assertEquals(RedeemStep.Confirm(week, canGoBack = false), session.step.value)
    }

    private fun openAttempt(target: ResetTarget? = ResetTarget("t", SOON, 2)) =
        ResetAttempt("acc", "five_hour", "open", NOW, target)

    private fun finished(session: RedeemSession) = assertIs<RedeemStep.Finished>(session.step.value)

    @Test
    fun `what the user can do with an unconfirmed attempt depends on the provider`() {
        val expected =
            mapOf(
                Provider.Codex to (true to false),
                Provider.Claude to (false to true),
                Provider.Grok to (false to true),
                Provider.ZAi to (false to false),
            )
        expected.forEach { (provider, can) ->
            val step =
                finished(
                    session(
                        ResetAvailability(listOf(fiveHour)),
                        ScriptedProvider(open = openAttempt()),
                        account = Account("acc", provider, "sam"),
                    ),
                )

            assertEquals(RedeemOutcome.Unconfirmed, step.outcome, "$provider")
            assertEquals(can, step.canTryAgain to step.canCheckAgain, "$provider")
            assertTrue(step.canUseAnother, "$provider")
        }
    }

    @Test
    fun `an attempt of an older version can be neither sent nor checked`() {
        val provider = ScriptedProvider(open = openAttempt(target = null))
        val step = finished(session(ResetAvailability(listOf(fiveHour)), provider, account = CODEX))

        assertFalse(step.canTryAgain || step.canCheckAgain)
    }

    @Test
    fun `an unconfirmed attempt is checked with its own key and never sent again`() = runTest {
        val provider =
            ScriptedProvider(open = openAttempt(), check = RedeemOutcome.Success(resetsLeft = 0))
        val session = session(ResetAvailability(listOf(fiveHour)), provider, account = CLAUDE)

        session.checkAgain()

        assertEquals(emptyList(), provider.redeems)
        assertEquals(listOf("five_hour" to "open"), provider.checks)
        assertEquals(RedeemStep.Finished(fiveHour, RedeemOutcome.Success(0)), session.step.value)
    }

    @Test
    fun `an unconfirmed attempt is sent again with its own key`() = runTest {
        val provider = ScriptedProvider(open = openAttempt())
        val session = session(ResetAvailability(listOf(fiveHour)), provider, account = CODEX)

        session.tryAgain()

        assertEquals(listOf("five_hour" to "open"), provider.redeems)
        assertEquals(RedeemOutcome.Success(null), finished(session).outcome)
    }

    /** Its key would otherwise start a new attempt, for the next reset. */
    @Test
    fun `an attempt that ended while the sheet was open is not sent again`() = runTest {
        val provider = ScriptedProvider(open = openAttempt())
        val session = session(ResetAvailability(listOf(fiveHour)), provider, account = CODEX)
        provider.open = null

        session.tryAgain()

        assertEquals(emptyList(), provider.redeems)
        val step = finished(session)
        assertEquals(RedeemOutcome.Unconfirmed, step.outcome)
        assertFalse(step.canTryAgain || step.canCheckAgain)
        assertTrue(step.canUseAnother)
    }

    @Test
    fun `an unconfirmed attempt that cannot be sent or checked does neither`() = runTest {
        val provider = ScriptedProvider(open = openAttempt())
        val session = session(ResetAvailability(listOf(fiveHour)), provider)

        session.tryAgain()
        session.checkAgain()

        assertEquals(emptyList(), provider.redeems + provider.checks)
    }

    @Test
    fun `an attempt whose pool is gone is still shown`() {
        val provider = ScriptedProvider(open = openAttempt())
        val step = finished(session(ResetAvailability(listOf(week)), provider))

        assertEquals("five_hour", step.pool?.id)
        assertEquals(RedeemOutcome.Unconfirmed, step.outcome)
    }

    @Test
    fun `using another reset gives up on the open attempt only when confirmed`() = runTest {
        val provider = ScriptedProvider(open = openAttempt())
        val session = session(ResetAvailability(listOf(fiveHour)), provider, keys("new"))

        session.useAnother()
        assertEquals(
            RedeemStep.Confirm(fiveHour, canGoBack = false, mayHaveUsedOne = true),
            session.step.value,
        )
        assertEquals(emptyList(), provider.closed)

        session.confirm()
        assertEquals(listOf("open"), provider.closed)
        assertEquals(listOf("five_hour" to "new"), provider.redeems)
    }

    @Test
    fun `the warning stays after the user picks a pool`() = runTest {
        val provider = ScriptedProvider(open = openAttempt())
        val session = session(ResetAvailability(listOf(fiveHour, week)), provider)

        session.useAnother()
        session.choose("week")

        assertTrue(assertIs<RedeemStep.Confirm>(session.step.value).mayHaveUsedOne)
    }

    @Test
    fun `a reset that needs a limit is offered but cannot be confirmed yet`() = runTest {
        val waiting = fiveHour.copy(status = ResetPoolStatus.WaitingForLimit)
        val provider = ScriptedProvider()
        val session = session(ResetAvailability(listOf(waiting)), provider)
        assertEquals(RedeemStep.Confirm(waiting, canGoBack = false), session.step.value)

        session.confirm()

        assertEquals(emptyList(), provider.redeems)
    }

    @Test
    fun `a reset the provider does not allow yet is offered but cannot be confirmed`() = runTest {
        val notYet = fiveHour.copy(status = ResetPoolStatus.NotUsableYet)
        val provider = ScriptedProvider()
        val session = session(ResetAvailability(listOf(notYet)), provider)
        assertEquals(RedeemStep.Confirm(notYet, canGoBack = false), session.step.value)

        session.confirm()

        assertEquals(emptyList(), provider.redeems)
    }

    @Test
    fun `queued pools are never offered`() {
        val queued = week.copy(status = ResetPoolStatus.Queued)
        val session = session(ResetAvailability(listOf(fiveHour, queued)))
        assertEquals(RedeemStep.Confirm(fiveHour, canGoBack = false), session.step.value)
    }

    @Test
    fun `with no reset left the session says so`() {
        val session = session(ResetAvailability(listOf(week.copy(available = 0))))
        assertIs<RedeemStep.Finished>(session.step.value)
        assertEquals(RedeemOutcome.NoCredit, (session.step.value as RedeemStep.Finished).outcome)
    }

    private fun session(
        availability: ResetAvailability,
        provider: ResetProvider = ScriptedProvider(),
        mintKey: () -> ResetAttemptKey = ResetAttemptKey::mint,
        intent: RedeemIntent = RedeemIntent.Use,
        account: Account = this.account,
    ) = RedeemSession(account, availability, provider, intent, mintKey)

    private fun keys(vararg values: String): () -> ResetAttemptKey {
        val queue = ArrayDeque(values.toList())
        return { ResetAttemptKey(queue.removeFirst()) }
    }

    private class ScriptedProvider(
        vararg outcomes: RedeemOutcome,
        val ask: AskOutcome = AskOutcome.Unsupported,
        val gate: CompletableDeferred<RedeemOutcome>? = null,
        val check: RedeemOutcome = RedeemOutcome.Unconfirmed,
        var open: ResetAttempt? = null,
    ) : ResetProvider {
        val closed = mutableListOf<String>()

        override fun openAttempt(account: Account): ResetAttempt? = open

        override fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) {
            closed += attemptKey.value
        }

        private val outcomes = ArrayDeque(outcomes.toList())
        val redeems = mutableListOf<Pair<String, String>>()
        val checks = mutableListOf<Pair<String, String>>()
        var next: ResetAvailability? = null

        override suspend fun check(
            account: Account,
            poolId: String,
            attemptKey: ResetAttemptKey,
        ): RedeemOutcome {
            checks += poolId to attemptKey.value
            return check
        }

        override suspend fun availability(account: Account): ResetAvailability? = next

        override suspend fun redeem(
            account: Account,
            poolId: String,
            attemptKey: ResetAttemptKey,
        ): RedeemOutcome {
            redeems += poolId to attemptKey.value
            return gate?.await() ?: outcomes.removeFirstOrNull() ?: RedeemOutcome.Success(null)
        }

        override suspend fun askForMore(account: Account): AskOutcome = ask
    }

    private companion object {
        val CODEX = Account("acc", Provider.Codex, "sam")
        val CLAUDE = Account("acc", Provider.Claude, "sam")
        val SOON: Instant = Instant.parse("2026-10-02T09:00:00Z")
        val NOW: Instant = Instant.parse("2026-09-30T12:00:00Z")
    }
}
