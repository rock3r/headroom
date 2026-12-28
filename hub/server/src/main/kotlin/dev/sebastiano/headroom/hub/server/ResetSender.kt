package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.data.account.ResetCredentials
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetRefresh
import dev.sebastiano.headroom.model.ResetTarget
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.ResetClients
import dev.sebastiano.headroom.quota.ResetPreparation
import dev.sebastiano.headroom.quota.ResetRedeemer
import kotlin.time.Clock
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.launch

/** What [HubResets] needs to know about the accounts. */
internal class ResetAccounts(
    val all: Flow<List<HubAccount>>,
    val list: suspend () -> List<HubAccount>,
    val refresh: suspend (accountId: String) -> Unit,
    val credentials: suspend (Account) -> ResetCredentials,
)

/**
 * Talks to the providers for [HubResets], which makes sure that an account has one attempt at a
 * time. Each step is saved before the next one starts.
 *
 * @param onSending runs right before an attempt can use a reset.
 */
internal class ResetSender(
    private val dao: ResetAttemptDao,
    private val events: ResetEventLog,
    private val clients: ResetClients,
    private val accounts: ResetAccounts,
    private val clock: Clock,
    private val work: CoroutineScope,
    private val onSending: (accountId: String) -> Unit,
) {
    /** Uses the next reset of [pool], if it is still the one that the user saw. */
    suspend fun redeem(
        account: Account,
        pool: ResetPool,
        key: String,
        request: UseReset,
    ): ResetAttemptEntity {
        val now = clock.now().toEpochMilliseconds()
        val attempt =
            ResetAttemptEntity(
                attemptKey = key,
                accountId = account.id,
                provider = account.provider.id,
                poolId = pool.id,
                poolLabel = pool.label,
                ticket = request.ticket,
                at = now,
                changedAt = now,
                state = LiveAttemptState.NotUsed,
            )
        val (redeemer, credentials) =
            when (val access = accessTo(account)) {
                is Access.Ready -> access
                is Access.Missing -> return attempt.unused(access.outcome)
            }
        val target =
            when (val prepared = redeemer.prepare(credentials, pool.id, key)) {
                is ResetPreparation.Ready -> prepared.target
                is ResetPreparation.Stopped -> return attempt.unused(prepared.outcome)
            }
        if (!target.isNextOf(pool)) {
            work.launch { accounts.refresh(account.id) }
            return attempt.copy(answer = LiveAttemptAnswer.Changed).also { dao.save(it) }
        }
        val sending =
            attempt.copy(
                at = clock.now().toEpochMilliseconds(),
                state = LiveAttemptState.Sending,
                targetId = target.id,
                expiresAt = target.expiresAt?.toEpochMilliseconds(),
                availableBefore = target.availableBefore,
            )
        onSending(account.id)
        dao.save(sending)
        return when (val outcome = redeemer.send(credentials, target, key)) {
            is RedeemOutcome.Success -> sending.used(account, outcome)
            RedeemOutcome.Unconfirmed ->
                sending.changed(LiveAttemptState.Unconfirmed).also { dao.save(it) }
            else -> sending.unused(outcome)
        }
    }

    /** Sends the request of [attempt] once more, for the same reset. */
    suspend fun sendAgain(
        account: Account,
        attempt: ResetAttemptEntity,
        target: ResetTarget,
    ): ResetAttemptEntity =
        attempt.settledBy(account) { access ->
            dao.save(attempt.changed(LiveAttemptState.Sending))
            access.redeemer.send(access.credentials, target, attempt.attemptKey)
        }

    /** Looks if the reset of [attempt] was used. It uses nothing. */
    suspend fun check(
        account: Account,
        attempt: ResetAttemptEntity,
        target: ResetTarget,
    ): ResetAttemptEntity =
        attempt.settledBy(account) {
            it.redeemer.check(it.credentials, target, attempt.attemptKey)
        }

    /** A "no" says nothing about the first request, so only a "yes" makes the attempt clear. */
    private suspend fun ResetAttemptEntity.settledBy(
        account: Account,
        ask: suspend (Access.Ready) -> RedeemOutcome,
    ): ResetAttemptEntity {
        val outcome =
            when (val access = accessTo(account)) {
                is Access.Ready -> ask(access)
                is Access.Missing -> access.outcome
            }
        if (outcome is RedeemOutcome.Success) return used(account, outcome)
        val answer = outcome.toAnswer().takeIf { outcome != RedeemOutcome.Unconfirmed }
        return copy(state = LiveAttemptState.Unconfirmed, answer = answer).also { dao.save(it) }
    }

    private suspend fun ResetAttemptEntity.used(
        account: Account,
        outcome: RedeemOutcome.Success,
    ): ResetAttemptEntity {
        val used =
            changed(LiveAttemptState.Used).copy(answer = null, resetsLeft = outcome.resetsLeft)
        dao.saveWith(used) {
            val sentAt = Instant.fromEpochMilliseconds(at)
            events.redeemed(account, poolId, ResetAttemptKey(attemptKey), sentAt)
        }
        work.launch {
            for (wait in LOOKS) {
                delay(wait)
                accounts.refresh(account.id)
                if (dao.byKey(attemptKey)?.isGone != false) break
            }
        }
        return used
    }

    private suspend fun ResetAttemptEntity.unused(outcome: RedeemOutcome): ResetAttemptEntity {
        val retryAt = (outcome as? RedeemOutcome.RateLimited)?.retryAfter?.toEpochMilliseconds()
        return changed(LiveAttemptState.NotUsed)
            .copy(answer = outcome.toAnswer(), retryAt = retryAt)
            .also { dao.save(it) }
    }

    private fun ResetAttemptEntity.changed(state: LiveAttemptState) = changed(state, clock.now())

    private sealed interface Access {
        data class Ready(val redeemer: ResetRedeemer, val credentials: ProviderCredentials) : Access

        class Missing(val outcome: RedeemOutcome) : Access
    }

    private suspend fun accessTo(account: Account): Access {
        val redeemer =
            clients.redeemer(account.provider) ?: return Access.Missing(RedeemOutcome.Unsupported)
        return when (val found = accounts.credentials(account)) {
            is ResetCredentials.Ready -> Access.Ready(redeemer, found.value)
            is ResetCredentials.Missing -> Access.Missing(found.outcome)
        }
    }

    private companion object {
        /** When to read the numbers after a reset. A provider can take a moment to show it. */
        val LOOKS = listOf(ResetRefresh.DELAY, 28.seconds, 90.seconds)
    }
}

private fun RedeemOutcome.toAnswer(): LiveAttemptAnswer =
    when (this) {
        RedeemOutcome.NothingToReset -> LiveAttemptAnswer.NothingToReset
        RedeemOutcome.NoCredit -> LiveAttemptAnswer.NoReset
        RedeemOutcome.Cooldown -> LiveAttemptAnswer.Cooldown
        RedeemOutcome.Ineligible,
        RedeemOutcome.Unsupported -> LiveAttemptAnswer.NotEligible
        RedeemOutcome.SignInAgain -> LiveAttemptAnswer.SignInAgain
        is RedeemOutcome.RateLimited -> LiveAttemptAnswer.RateLimited
        is RedeemOutcome.Failed ->
            if (kind == QuotaErrorKind.Network) LiveAttemptAnswer.Network
            else LiveAttemptAnswer.Unknown
        is RedeemOutcome.Success,
        RedeemOutcome.Unconfirmed -> LiveAttemptAnswer.Unknown
    }
