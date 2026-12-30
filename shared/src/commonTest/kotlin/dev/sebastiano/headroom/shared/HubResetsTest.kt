package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.accounts.HubResets
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubResetAnswer
import dev.sebastiano.headroom.hub.client.HubResetRequest
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveAsk
import dev.sebastiano.headroom.hub.protocol.LiveAskAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttempt
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveDoubt
import dev.sebastiano.headroom.hub.protocol.LiveQuota
import dev.sebastiano.headroom.hub.protocol.LiveResetPool
import dev.sebastiano.headroom.hub.protocol.LiveResetStatus
import dev.sebastiano.headroom.hub.protocol.LiveResets
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.HubResetProblem
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.RedeemSession
import dev.sebastiano.headroom.model.RedeemStep
import dev.sebastiano.headroom.model.ResetAttemptKey
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

/** Uses resets of an account on a hub, as the open sheet does it. */
@OptIn(ExperimentalCoroutinesApi::class)
class HubResetsTest {
    private val hub = FakeHub()
    private val account = Account("theirs", Provider.Grok, "alex@example.com")

    @Test
    fun `a reset goes to the hub with the ticket that the user saw`() = runTest {
        val session = open(pool(2, "first"))
        // The numbers change while the user looks at the old ones.
        show(pool(1, "second"))
        answer { HubResetAnswer.Refused(ResetRefusalReason.OldTicket) }
        session.redeem.confirm()

        val sent = assertIs<HubResetRequest.Use>(hub.resetRequests.single())
        assertEquals(UseReset("pool", "first"), sent.content)
        assertIs<RedeemOutcome.Failed>(session.outcome)
        assertEquals(HubResetProblem.Changed, session.resets.problem)
    }

    @Test
    fun `each answer of the hub has its outcome`() = runTest {
        val session = open(pool(2, "first"))
        suspend fun outcome(state: LiveAttemptState, answer: LiveAttemptAnswer? = null) =
            session.resets.let { resets ->
                answer {
                    HubResetAnswer.Attempt(
                        attempt(it.key, state)
                            .copy(answer = answer, resetsLeft = 1, retryAt = 5000),
                    )
                }
                resets.redeem(account, "pool", newKey())
            }
        val notUsed = LiveAttemptState.NotUsed
        assertEquals(RedeemOutcome.Success(1), outcome(LiveAttemptState.Used))
        assertEquals(
            RedeemOutcome.NothingToReset,
            outcome(notUsed, LiveAttemptAnswer.NothingToReset),
        )
        assertEquals(RedeemOutcome.NoCredit, outcome(notUsed, LiveAttemptAnswer.NoReset))
        assertEquals(RedeemOutcome.Cooldown, outcome(notUsed, LiveAttemptAnswer.Cooldown))
        assertEquals(RedeemOutcome.Ineligible, outcome(notUsed, LiveAttemptAnswer.NotEligible))
        assertEquals(RedeemOutcome.SignInAgain, outcome(notUsed, LiveAttemptAnswer.SignInAgain))
        assertEquals(
            RedeemOutcome.RateLimited(Instant.fromEpochSeconds(5)),
            outcome(notUsed, LiveAttemptAnswer.RateLimited),
        )
        assertEquals(
            RedeemOutcome.Failed(QuotaErrorKind.Network),
            outcome(notUsed, LiveAttemptAnswer.Network),
        )
        assertNull(session.resets.problem)
        assertIs<RedeemOutcome.Failed>(outcome(notUsed, LiveAttemptAnswer.Changed))
        assertEquals(HubResetProblem.Changed, session.resets.problem)
        answer { HubResetAnswer.Refused(ResetRefusalReason.Busy) }
        assertEquals(RedeemOutcome.Cooldown, session.resets.redeem(account, "pool", newKey()))
        assertNull(session.resets.problem)
    }

    @Test
    fun `a request without an answer is sent again with the same key`() = runTest {
        val session = open(pool(2, "first"))
        var tries = 0
        hub.onReset = {
            if (++tries < 3) HubAnswer.Unreachable
            else HubAnswer.Ok(HubResetAnswer.Attempt(attempt(it.key, LiveAttemptState.Used)))
        }
        session.redeem.confirm()
        assertEquals(3, hub.resetRequests.size)
        assertEquals(1, hub.resetRequests.toSet().size)
        assertIs<RedeemOutcome.Success>(session.outcome)
    }

    @Test
    fun `a request that never gets an answer may have used a reset`() = runTest {
        val session = open(pool(2, "first"))
        session.redeem.confirm()
        assertEquals(RedeemOutcome.Unconfirmed, session.outcome)
        // The hub knows the key, so it is safe for every provider.
        assertTrue(session.finished.canTryAgain)
        assertFalse(session.finished.canCheckAgain)

        answer { HubResetAnswer.Attempt(attempt(it.key, LiveAttemptState.Used)) }
        session.redeem.tryAgain()
        assertIs<RedeemOutcome.Success>(session.outcome)
        assertEquals(1, hub.resetRequests.toSet().size)
    }

    @Test
    fun `a hub that cannot be found used nothing`() = runTest {
        val session = open(pool(2, "first"))
        hub.isAway = true
        session.redeem.confirm()
        assertIs<RedeemOutcome.Failed>(session.outcome)
        assertEquals(HubResetProblem.Away, session.resets.problem)
        assertEquals(emptyList(), hub.resetRequests)
    }

    @Test
    fun `an unclear attempt can be checked but not sent again`() = runTest {
        val can = setOf(LiveAttemptAction.CHECK, LiveAttemptAction.CLOSE)
        val session = open(pool(2, ticket = null), attempt("k", UNCLEAR, can))
        assertEquals(RedeemOutcome.Unconfirmed, session.outcome)
        assertTrue(session.finished.canCheckAgain)
        assertFalse(session.finished.canTryAgain)

        answer { HubResetAnswer.Attempt(attempt("k", LiveAttemptState.Used)) }
        session.redeem.checkAgain()
        assertEquals(settle(LiveAttemptAction.CHECK), hub.resetRequests.single())
        assertIs<RedeemOutcome.Success>(session.outcome)
    }

    @Test
    fun `a retry goes to the attempt that the hub has`() = runTest {
        val session =
            open(pool(2, ticket = null), attempt("k", UNCLEAR, setOf(LiveAttemptAction.RETRY)))
        answer { HubResetAnswer.Attempt(attempt("k", LiveAttemptState.Used)) }
        session.redeem.tryAgain()
        assertEquals(settle(LiveAttemptAction.RETRY), hub.resetRequests.single())
        assertIs<RedeemOutcome.Success>(session.outcome)
    }

    @Test
    fun `an unclear answer can be checked before the state shows it`() = runTest {
        val session = open(pool(2, "first"))
        answer {
            HubResetAnswer.Attempt(attempt(it.key, UNCLEAR, setOf(LiveAttemptAction.CHECK)))
        }
        session.redeem.confirm()
        assertTrue(session.finished.canCheckAgain)
        assertFalse(session.finished.canTryAgain)
    }

    @Test
    fun `another reset is used only after the unclear attempt is closed`() = runTest {
        val session = open(pool(2, ticket = null), attempt("k", UNCLEAR))
        session.redeem.useAnother()
        assertEquals(emptyList(), hub.resetRequests)
        answer {
            if (it is HubResetRequest.Use) {
                HubResetAnswer.Attempt(attempt(it.key, LiveAttemptState.Used))
            } else {
                show(pool(2, "second"))
                HubResetAnswer.Attempt(attempt("k", LiveAttemptState.Closed))
            }
        }
        assertTrue(assertIs<RedeemStep.Confirm>(session.redeem.step.value).mayHaveUsedOne)
        session.redeem.confirm()
        assertEquals(settle(LiveAttemptAction.CLOSE), hub.resetRequests.first())
        val used = assertIs<HubResetRequest.Use>(hub.resetRequests.last())
        assertEquals("second", used.content.ticket)
        assertEquals(2, hub.resetRequests.size)
        assertIs<RedeemOutcome.Success>(session.outcome)
    }

    @Test
    fun `no other reset is used when the list has changed since`() = runTest {
        val session = open(pool(2, ticket = null), attempt("k", UNCLEAR))
        session.redeem.useAnother()
        answer {
            show(pool(1, "second"))
            HubResetAnswer.Attempt(attempt("k", LiveAttemptState.Closed))
        }
        session.redeem.confirm()
        assertEquals(listOf<HubResetRequest>(settle(LiveAttemptAction.CLOSE)), hub.resetRequests)
        assertEquals(HubResetProblem.Changed, session.resets.problem)
    }

    @Test
    fun `no other reset is used when the unclear one turns out to be used`() = runTest {
        val session = open(pool(2, ticket = null), attempt("k", UNCLEAR))
        session.redeem.useAnother()
        answer {
            show(pool(2, "second"))
            HubResetAnswer.Attempt(attempt("k", LiveAttemptState.Used))
        }
        session.redeem.confirm()
        assertEquals(1, hub.resetRequests.size)
        assertEquals(HubResetProblem.Changed, session.resets.problem)
    }

    @Test
    fun `no other reset is used when the hub gives no new ticket`() = runTest {
        val session = open(pool(2, ticket = null), attempt("k", UNCLEAR))
        session.redeem.useAnother()
        answer { HubResetAnswer.Attempt(attempt("k", LiveAttemptState.Closed)) }
        session.redeem.confirm()
        assertEquals(1, hub.resetRequests.size)
        assertEquals(HubResetProblem.Changed, session.resets.problem)
    }

    @Test
    fun `the unclear attempt stays when the hub does not hear that the user gave up`() = runTest {
        val session = open(pool(2, ticket = null), attempt("k", UNCLEAR))
        session.redeem.useAnother()
        session.redeem.confirm()
        assertEquals(HubResetProblem.Away, session.resets.problem)
        assertEquals("k", session.resets.openAttempt(account)?.key)
    }

    @Test
    fun `the user hears that a used reset may still be in the list`() = runTest {
        val doubt = LiveDoubt("in doubt", usedAt = 9_000)
        val session = open(pool(2, ticket = null).copy(doubt = doubt))
        val step = assertIs<RedeemStep.Confirm>(session.redeem.step.value)
        assertEquals(Instant.fromEpochSeconds(9), step.usedAt)
        session.redeem.confirm()
        val sent = assertIs<HubResetRequest.Use>(hub.resetRequests.first())
        assertEquals("in doubt", sent.content.ticket)
    }

    @Test
    fun `an unclear answer counts although the state still says that the hub sends`() = runTest {
        val session = open(pool(2, "first"))
        answer {
            show(pool(2, null), attempt(it.key, LiveAttemptState.Sending))
            HubResetAnswer.Attempt(attempt(it.key, UNCLEAR, setOf(LiveAttemptAction.CHECK)))
        }
        session.redeem.confirm()
        assertEquals(RedeemOutcome.Unconfirmed, session.outcome)
        assertTrue(session.finished.canCheckAgain)

        // The state is the newer one as soon as the attempt has ended.
        show(pool(1, "second"), attempt(hub.resetRequests.last().key, LiveAttemptState.Used))
        assertNull(session.resets.openAttempt(account))
    }

    @Test
    fun `a settled attempt is not open although the state still says that it is unclear`() =
        runTest {
            val unclear = attempt("k", UNCLEAR, setOf(LiveAttemptAction.CHECK))
            val session = open(pool(2, null), unclear)
            answer { HubResetAnswer.Attempt(attempt("k", LiveAttemptState.Used)) }
            session.redeem.checkAgain()
            assertIs<RedeemOutcome.Success>(session.outcome)
            assertNull(session.resets.openAttempt(account))
        }

    @Test
    fun `each answer to an ask has its outcome`() = runTest {
        val resets = open(pool(2, "first")).resets
        suspend fun outcome(answer: LiveAskAnswer): AskOutcome {
            answer { HubResetAnswer.Asked(LiveAsk(answer, retryAt = 5000)) }
            return resets.askForMore(account)
        }
        val later = AskOutcome.NotYet(Instant.fromEpochSeconds(5))
        assertEquals(AskOutcome.Granted(null), outcome(LiveAskAnswer.Granted))
        assertEquals(later, outcome(LiveAskAnswer.NotYet))
        assertEquals(AskOutcome.Throttled, outcome(LiveAskAnswer.Throttled))
        assertEquals(AskOutcome.Unsupported, outcome(LiveAskAnswer.Unsupported))
        assertEquals(failed(QuotaErrorKind.Auth), outcome(LiveAskAnswer.SignInAgain))
        assertEquals(failed(QuotaErrorKind.Network), outcome(LiveAskAnswer.Network))
        assertEquals(failed(QuotaErrorKind.Unknown), outcome(LiveAskAnswer.Unknown))
        answer { HubResetAnswer.Refused(ResetRefusalReason.Busy) }
        assertEquals(AskOutcome.Throttled, resets.askForMore(account))
        assertEquals(8, hub.resetRequests.map { it.key }.toSet().size)
    }

    @Test
    fun `an ask without an answer is sent again with the same key`() = runTest {
        val resets = open(pool(2, "first")).resets
        var tries = 0
        hub.onReset = {
            if (++tries < 3) HubAnswer.Unreachable
            else HubAnswer.Ok(HubResetAnswer.Asked(LiveAsk(LiveAskAnswer.Granted)))
        }
        assertEquals(AskOutcome.Granted(null), resets.askForMore(account))
        assertEquals(3, hub.resetRequests.size)
        assertEquals(1, hub.resetRequests.toSet().size)

        hub.onReset = { HubAnswer.Unreachable }
        assertEquals(failed(QuotaErrorKind.Network), resets.askForMore(account))
    }

    private fun failed(kind: QuotaErrorKind) = AskOutcome.Failed(kind)

    private class Open(val resets: HubResets, val redeem: RedeemSession) {
        val finished
            get() = assertIs<RedeemStep.Finished>(redeem.step.value)

        val outcome
            get() = finished.outcome
    }

    private suspend fun TestScope.open(
        pool: LiveResetPool,
        vararg attempts: LiveAttempt,
    ): Open {
        val link = HubLink(hub, ForgetfulHubMemory(), ForgetfulHubState(), backgroundScope)
        link.controller.open(pairingLinkToHub.text)
        link.controller.confirm("Studio")
        settle()
        link.controller.enter("123456")
        settle()
        show(pool, *attempts)
        return session(link.live)
    }

    private suspend fun session(live: HubLive): Open {
        val resets = HubResets(live, account.id)
        val availability = checkNotNull(resets.availability(account))
        return Open(resets, RedeemSession(account, availability, resets).also { it.start() })
    }

    private fun TestScope.settle() {
        advanceTimeBy(1.seconds)
        runCurrent()
    }

    private fun answer(with: suspend (HubResetRequest) -> HubResetAnswer) {
        hub.onReset = { HubAnswer.Ok(with(it)) }
    }

    private var number = 0L

    private suspend fun show(pool: LiveResetPool, vararg attempts: LiveAttempt) {
        val account =
            LiveAccount(
                id = "theirs",
                provider = "grok",
                providerName = "Grok",
                label = "alex@example.com",
                quota = LiveQuota(fetchedAt = 1, resets = LiveResets(listOf(pool))),
                can = setOf(LiveCapability.USE_RESET),
                attempts = attempts.toList(),
            )
        val settings = LiveSettings(syncMinutes = 15, keepLongHistory = true)
        hub.states.emit(HubAnswer.Ok(LiveState(++number, listOf(account), settings)))
        delay(1.milliseconds)
    }

    private fun pool(available: Int, ticket: String?) =
        LiveResetPool(
            id = "pool",
            label = "Resets",
            available = available,
            status = LiveResetStatus.Ready,
            ticket = ticket,
        )

    private fun attempt(key: String, state: LiveAttemptState, can: Set<String> = emptySet()) =
        LiveAttempt(key, "pool", "Resets", state, at = 1_000, can = can)

    private fun settle(action: String) = HubResetRequest.Settle("theirs", "k", action)

    private fun newKey() = ResetAttemptKey("key ${++number}")

    private companion object {
        val UNCLEAR = LiveAttemptState.Unconfirmed
    }
}
