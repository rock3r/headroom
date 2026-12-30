package dev.sebastiano.headroom.hub.accounts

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
import dev.sebastiano.headroom.hub.protocol.LiveResetPool
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.HubResetProblem
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.ResetSettling
import dev.sebastiano.headroom.model.ResetTarget
import dev.sebastiano.headroom.model.isSameExpiryAs
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.firstOrNull
import kotlinx.coroutines.flow.mapNotNull
import kotlinx.coroutines.withTimeoutOrNull

/**
 * Uses a reset of one account through the hub, for one opening of the redeem sheet. The hub keeps
 * the attempts, so a sheet on another device, or after a restart, shows the same one. It takes a
 * request only with the ticket that goes with the numbers that the user saw.
 *
 * @param shown the resets in the sheet, when these are not the newest ones. If they differ, the
 *   sheet can use none of them.
 */
public class HubResets(
    private val live: HubLive,
    private val accountId: String,
    shown: ResetAvailability? = null,
) : ResetProvider {
    private var seen: List<LiveResetPool> =
        if (shown == null || shown == newest) pools else emptyList()

    /** A request that may have arrived, although no answer came. */
    private var unanswered: HubResetRequest.Use? = null

    /** The last attempt that the hub told of in an answer. */
    private var last: LiveAttempt? = null

    /** The attempt to give up on when the user confirms another one. */
    private var givenUp: String? = null

    override var problem: HubResetProblem? = null
        private set

    override suspend fun availability(account: Account): ResetAvailability? {
        seen = pools
        return newest
    }

    override suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome {
        problem = null
        val key = attemptKey.value
        if (unclear?.key == key) return settle(key, LiveAttemptAction.RETRY)
        val again = unanswered?.takeIf { it.key == key }
        if (again != null) return use(again)
        val saw = seen.find { it.id == poolId }
        val before = givenUp
        val ticket =
            if (before == null) saw?.anyTicket
            else {
                giveUp(before)?.let {
                    return tell(nothingUsed(it))
                }
                saw?.let { newTicket(it) }
            }
        return if (ticket == null) tell(nothingUsed(HubResetProblem.Changed))
        else use(HubResetRequest.Use(accountId, key, UseReset(poolId, ticket)))
    }

    override fun openAttempt(account: Account): ResetAttempt? {
        unclear?.let { attempt ->
            return ResetAttempt(
                accountId = accountId,
                poolId = attempt.poolId,
                key = attempt.key,
                at = Instant.fromEpochMilliseconds(attempt.at),
                // The hub knows which one it is.
                target = ResetTarget(attempt.key, attempt.expiresAt?.toInstant()),
                isAutomatic = attempt.isAutomatic,
            )
        }
        return unanswered?.let {
            ResetAttempt(
                accountId = accountId,
                poolId = it.content.poolId,
                key = it.key,
                at = Instant.DISTANT_PAST,
                target = ResetTarget(it.key, expiresAt = null),
            )
        }
    }

    override fun settling(account: Account): ResetSettling {
        val attempt = unclear
        // The hub never uses a second reset for a request that it knows.
        return if (attempt == null) ResetSettling(canSendAgain = true, canCheck = false)
        else
            ResetSettling(
                canSendAgain = LiveAttemptAction.RETRY in attempt.can,
                canCheck = LiveAttemptAction.CHECK in attempt.can,
            )
    }

    override fun doubtfulUse(account: Account, poolId: String): Instant? =
        seen.find { it.id == poolId }?.doubt?.usedAt?.toInstant()

    override fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) {
        givenUp = attemptKey.value
    }

    override suspend fun check(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome = settle(attemptKey.value, LiveAttemptAction.CHECK)

    /** The hub asks only once for a key, so a request without an answer can go again. */
    override suspend fun askForMore(account: Account): AskOutcome {
        val request = HubResetRequest.Ask(accountId, ResetAttemptKey.mint().value)
        repeat(TRIES) { tried ->
            if (tried > 0) delay(PAUSE)
            val answer = live.reset(request)
            if (answer is HubAnswer.Ok) return answer.value.toAskOutcome()
        }
        return AskOutcome.Failed(QuotaErrorKind.Network)
    }

    private val hubAccount: LiveAccount?
        get() = live.view.value?.state?.accounts?.find { it.id == accountId }

    private val newest: ResetAvailability?
        get() = hubAccount?.toState()?.snapshot?.resets

    private val pools: List<LiveResetPool>
        get() = hubAccount?.quota?.resets?.pools.orEmpty()

    /**
     * The attempt that the hub knows nothing certain about. Its answer can come before its state.
     */
    private val unclear: LiveAttempt?
        get() {
            val shown = hubAccount?.attempts.orEmpty()
            val told = last
            val same = shown.find { it.key == told?.key }
            val attempts =
                if (told == null || (same != null && same.state.step >= told.state.step)) shown
                else shown - setOfNotNull(same) + told
            return attempts.find { it.state == LiveAttemptState.Unconfirmed }
        }

    private suspend fun use(request: HubResetRequest.Use): RedeemOutcome {
        repeat(TRIES) { tried ->
            if (tried > 0) delay(PAUSE)
            when (val answer = live.reset(request)) {
                is HubAnswer.Ok -> {
                    return tell(remember(answer.value))
                }
                // The hub cannot be found, or does not know this device, so it did not take it.
                null,
                HubAnswer.OtherCertificate,
                HubAnswer.UnknownDevice ->
                    if (unanswered == null) return tell(nothingUsed(HubResetProblem.Away))
                else -> unanswered = request
            }
        }
        return RedeemOutcome.Unconfirmed
    }

    /**
     * An attempt is settled by one request only: the user decides about each. It stays unclear when
     * the hub refuses.
     */
    private suspend fun settle(key: String, action: String): RedeemOutcome {
        val answer = live.reset(HubResetRequest.Settle(accountId, key, action))
        val attempt = (answer as? HubAnswer.Ok)?.value as? HubResetAnswer.Attempt
        return if (attempt == null) RedeemOutcome.Unconfirmed else tell(remember(attempt))
    }

    private fun remember(answer: HubResetAnswer): HubResult {
        unanswered = null
        last = (answer as? HubResetAnswer.Attempt)?.attempt
        return answer.toResult()
    }

    /** Returns why the user cannot go on to another reset, or null. */
    private suspend fun giveUp(key: String): HubResetProblem? {
        val close = HubResetRequest.Settle(accountId, key, LiveAttemptAction.CLOSE)
        val answer = live.reset(close) as? HubAnswer.Ok ?: return HubResetProblem.Away
        givenUp = null
        unanswered = null
        last = null
        // The hub may never have got a request without an answer. Then it has nothing to close.
        val attempt = (answer.value as? HubResetAnswer.Attempt)?.attempt
        // The hub knows by now that the reset was used, so the user must decide again.
        return HubResetProblem.Changed.takeIf { attempt?.state == LiveAttemptState.Used }
    }

    /** The hub gives one once the attempt before is closed. The resets must still be the same. */
    private suspend fun newTicket(saw: LiveResetPool): String? =
        withTimeoutOrNull(LONGEST_WAIT) {
                live.view
                    .mapNotNull { view ->
                        view
                            ?.state
                            ?.accounts
                            ?.find { it.id == accountId }
                            ?.takeIf { unclear == null }
                            ?.quota
                            ?.resets
                            ?.pools
                            ?.find { it.id == saw.id && it.anyTicket != null }
                    }
                    .firstOrNull()
            }
            ?.takeIf { it.hasSameResetsAs(saw) }
            ?.anyTicket

    private fun tell(result: HubResult): RedeemOutcome {
        problem = result.problem
        return result.outcome
    }

    private companion object {
        const val TRIES = 3
        val PAUSE = 2.seconds
        val LONGEST_WAIT = 10.seconds
    }
}

/** The normal one, or the one for which the user gets a warning. */
internal val LiveResetPool.anyTicket: String?
    get() = ticket ?: doubt?.ticket

/** @property problem why it used nothing, when it was not the provider. */
private class HubResult(val outcome: RedeemOutcome, val problem: HubResetProblem? = null)

private fun nothingUsed(problem: HubResetProblem?) =
    HubResult(RedeemOutcome.Failed(QuotaErrorKind.Unknown), problem)

/** An attempt goes through these steps in this order, except when the user sends it again. */
private val LiveAttemptState.step: Int
    get() =
        when (this) {
            LiveAttemptState.Sending -> 0
            LiveAttemptState.Unconfirmed -> 1
            LiveAttemptState.Used,
            LiveAttemptState.NotUsed,
            LiveAttemptState.Closed -> 2
        }

private fun HubResetAnswer.toResult(): HubResult =
    when (this) {
        is HubResetAnswer.Attempt -> attempt.result()
        is HubResetAnswer.Refused ->
            when (reason) {
                ResetRefusalReason.Busy -> HubResult(RedeemOutcome.Cooldown)
                ResetRefusalReason.OldTicket -> nothingUsed(HubResetProblem.Changed)
                else -> nothingUsed(null)
            }
        is HubResetAnswer.Asked -> nothingUsed(null)
    }

private fun HubResetAnswer.toAskOutcome(): AskOutcome =
    when (this) {
        is HubResetAnswer.Asked -> ask.toOutcome()
        // Another device asks right now.
        is HubResetAnswer.Refused ->
            if (reason == ResetRefusalReason.Busy) AskOutcome.Throttled
            else AskOutcome.Failed(QuotaErrorKind.Unknown)
        is HubResetAnswer.Attempt -> AskOutcome.Failed(QuotaErrorKind.Unknown)
    }

private fun LiveAsk.toOutcome(): AskOutcome =
    when (answer) {
        LiveAskAnswer.Granted -> AskOutcome.Granted(poolId = null)
        LiveAskAnswer.NotYet -> AskOutcome.NotYet(retryAt?.toInstant())
        LiveAskAnswer.Throttled -> AskOutcome.Throttled
        LiveAskAnswer.SignInAgain -> AskOutcome.Failed(QuotaErrorKind.Auth)
        LiveAskAnswer.Network -> AskOutcome.Failed(QuotaErrorKind.Network)
        LiveAskAnswer.Unsupported -> AskOutcome.Unsupported
        LiveAskAnswer.Unknown -> AskOutcome.Failed(QuotaErrorKind.Unknown)
    }

private fun LiveAttempt.result(): HubResult =
    when (state) {
        LiveAttemptState.Used -> HubResult(RedeemOutcome.Success(resetsLeft))
        LiveAttemptState.NotUsed ->
            if (answer == LiveAttemptAnswer.Changed) nothingUsed(HubResetProblem.Changed)
            else HubResult(whyNotUsed())
        LiveAttemptState.Sending,
        LiveAttemptState.Unconfirmed,
        LiveAttemptState.Closed -> HubResult(RedeemOutcome.Unconfirmed)
    }

private fun LiveAttempt.whyNotUsed(): RedeemOutcome =
    when (answer) {
        LiveAttemptAnswer.NothingToReset -> RedeemOutcome.NothingToReset
        LiveAttemptAnswer.NoReset -> RedeemOutcome.NoCredit
        LiveAttemptAnswer.Cooldown -> RedeemOutcome.Cooldown
        LiveAttemptAnswer.NotEligible -> RedeemOutcome.Ineligible
        LiveAttemptAnswer.RateLimited -> RedeemOutcome.RateLimited(retryAt?.toInstant())
        LiveAttemptAnswer.SignInAgain -> RedeemOutcome.SignInAgain
        LiveAttemptAnswer.Network -> RedeemOutcome.Failed(QuotaErrorKind.Network)
        else -> RedeemOutcome.Failed(QuotaErrorKind.Unknown)
    }

private fun LiveResetPool.hasSameResetsAs(other: LiveResetPool): Boolean =
    available == other.available &&
        expiries.size == other.expiries.size &&
        expiries.sorted().zip(other.expiries.sorted()).all { (a, b) ->
            a.toInstant().isSameExpiryAs(b.toInstant())
        }

private fun Long.toInstant() = Instant.fromEpochMilliseconds(this)
