package dev.sebastiano.headroom.data.account

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAttempts
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetDeadline
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.ResetTarget
import dev.sebastiano.headroom.model.canRedeemResets
import dev.sebastiano.headroom.model.canSendResetAgain
import dev.sebastiano.headroom.model.isSameExpiryAs
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.ResetClients
import dev.sebastiano.headroom.quota.ResetLog
import dev.sebastiano.headroom.quota.ResetLogRedaction
import dev.sebastiano.headroom.quota.ResetPreparation
import dev.sebastiano.headroom.quota.ResetRedeemer
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.io.IOException

/**
 * The resets of the signed-in accounts. Their availability comes from the last sync, which reads it
 * with the usage and stores it with the snapshot; this class makes no call to read it. Redeeming
 * goes to the provider's [dev.sebastiano.headroom.quota.ResetRedeemer], and asking for another
 * reset to its [dev.sebastiano.headroom.quota.ResetAsker], with a credential that works now, and so
 * does a check of an unconfirmed redeem. They only run for the providers whose resets Headroom can
 * use ([dev.sebastiano.headroom.model.canRedeemResets]).
 *
 * A redeem chooses the reset, saves the attempt with that choice in [attempts], and only then sends
 * it. Until a clear answer comes, the account uses no other reset.
 */
public class SyncedResetProvider(
    /**
     * The accounts as storage holds them now, such as
     * [dev.sebastiano.headroom.model.QuotaRepository.current].
     */
    private val accounts: suspend () -> List<AccountState>,
    private val fetcher: AccountQuotaFetcher,
    private val clients: ResetClients,
    private val attempts: ResetAttempts,
    private val clock: () -> Instant = Clock.System::now,
    private val log: ResetLog = ResetLog.None,
) : ResetProvider {
    private val lock = SynchronizedObject()
    private val busyAccounts = mutableSetOf<String>()

    override suspend fun availability(account: Account): ResetAvailability? =
        accounts().firstOrNull { it.account.id == account.id }?.snapshot?.resets

    override suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome {
        val redeemer = clients.redeemer(account.provider)?.takeIf { redeems(account) }
        val outcome =
            when {
                redeemer == null -> RedeemOutcome.Unsupported
                !synchronized(lock) { busyAccounts.add(account.id) } -> RedeemOutcome.Cooldown
                else ->
                    try {
                        redeemAlone(redeemer, account, poolId, attemptKey.value)
                    } finally {
                        synchronized(lock) { busyAccounts.remove(account.id) }
                    }
            }
        log.debug(
            "${account.provider.id} use account ${ResetLogRedaction.shortHash(account.id)} " +
                "pool $poolId key ${attemptKey.value}: $outcome",
        )
        return outcome
    }

    private suspend fun redeemAlone(
        redeemer: ResetRedeemer,
        account: Account,
        poolId: String,
        key: String,
    ): RedeemOutcome {
        val open = attempts.open(account.id)
        // Another reset must wait until this one is settled.
        if (open != null && open.key != key) return RedeemOutcome.Unconfirmed
        val credentials =
            when (val found = credentialsOf(account)) {
                is Credentials.Ready -> found.value
                is Credentials.Missing ->
                    return if (open == null) found.outcome else stillOpen(found.outcome)
            }
        if (open != null) return sendAgain(redeemer, credentials, open)
        val target =
            when (val prepared = redeemer.prepare(credentials, poolId, key)) {
                is ResetPreparation.Ready -> prepared.target
                is ResetPreparation.Stopped -> return prepared.outcome
            }
        // The reset that was about to expire is gone: the next one must not take its place.
        if (!isAllowed(account.id, poolId, target)) return RedeemOutcome.NoCredit
        val isAutomatic = ResetDeadline.onlyResetExpiringAt() != null
        val attempt =
            ResetAttempt(account.id, poolId, key, clock(), target, isAutomatic = isAutomatic)
        if (!attempts.start(attempt)) {
            return RedeemOutcome.Failed(QuotaErrorKind.Unknown)
        }
        return redeemer.send(credentials, target, key).also { outcome ->
            when (outcome) {
                is RedeemOutcome.Success -> attempts.markUsed(key)
                RedeemOutcome.Unconfirmed -> Unit
                else -> attempts.remove(key)
            }
        }
    }

    /** When Headroom uses a reset by itself, it must be the one about to expire, and only once. */
    private suspend fun isAllowed(accountId: String, poolId: String, target: ResetTarget): Boolean {
        val only = ResetDeadline.onlyResetExpiringAt() ?: return true
        return target.expiresAt?.isSameExpiryAs(only) == true &&
            !attempts.isSpent(accountId, poolId, target)
    }

    private suspend fun sendAgain(
        redeemer: ResetRedeemer,
        credentials: ProviderCredentials,
        open: ResetAttempt,
    ): RedeemOutcome {
        val target = open.target
        if (target == null || !redeemer.provider.canSendResetAgain()) {
            return RedeemOutcome.Unconfirmed
        }
        val outcome = redeemer.send(credentials, target, open.key)
        if (outcome is RedeemOutcome.Success) attempts.markUsed(open.key)
        return stillOpen(outcome)
    }

    /**
     * A "no" to a second try says nothing about the first one, whose answer was lost. Only the need
     * to sign in again is worth telling the user.
     */
    private fun stillOpen(outcome: RedeemOutcome): RedeemOutcome =
        if (outcome is RedeemOutcome.Success || outcome == RedeemOutcome.SignInAgain) outcome
        else RedeemOutcome.Unconfirmed

    override fun openAttempt(account: Account): ResetAttempt? = attempts.open(account.id)

    override fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) {
        attempts.close(attemptKey.value)
    }

    override suspend fun check(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome {
        val redeemer =
            clients.redeemer(account.provider)?.takeIf { redeems(account) }
                ?: return RedeemOutcome.Unconfirmed
        val target =
            attempts.open(account.id)?.takeIf { it.key == attemptKey.value }?.target
                ?: return RedeemOutcome.Unconfirmed
        // Without a credential the status cannot be read, so the attempt stays unconfirmed and
        // keeps its key.
        val outcome =
            when (val credentials = credentialsOf(account)) {
                is Credentials.Ready -> redeemer.check(credentials.value, target, attemptKey.value)
                is Credentials.Missing -> RedeemOutcome.Unconfirmed
            }
        if (outcome is RedeemOutcome.Success) attempts.markUsed(attemptKey.value)
        log.debug(
            "${account.provider.id} check account ${ResetLogRedaction.shortHash(account.id)} " +
                "pool $poolId key ${attemptKey.value}: $outcome",
        )
        return outcome
    }

    override suspend fun askForMore(account: Account): AskOutcome {
        val asker =
            clients.asker(account.provider)?.takeIf { redeems(account) }
                ?: return AskOutcome.Unsupported
        val outcome =
            when (val credentials = credentialsOf(account)) {
                is Credentials.Ready -> asker.ask(credentials.value)
                is Credentials.Missing ->
                    when (val missing = credentials.outcome) {
                        is RedeemOutcome.Failed -> AskOutcome.Failed(missing.kind)
                        else -> AskOutcome.Failed(QuotaErrorKind.Auth)
                    }
            }
        log.debug(
            "${account.provider.id} ask account ${ResetLogRedaction.shortHash(account.id)}: $outcome",
        )
        return outcome
    }

    /** Redeems, checks and asks only run for the providers whose resets Headroom can use. */
    private fun redeems(account: Account): Boolean = account.provider.canRedeemResets()

    private suspend fun credentialsOf(account: Account): Credentials =
        try {
            Credentials.Ready(fetcher.providerCredentials(account))
        } catch (failure: AuthException) {
            Credentials.Missing(failure.toOutcome())
        } catch (_: IOException) {
            Credentials.Missing(RedeemOutcome.Failed(QuotaErrorKind.Unknown))
        }

    private fun AuthException.toOutcome(): RedeemOutcome =
        when (this) {
            is AuthException.Network,
            is AuthException.TimedOut -> RedeemOutcome.Failed(QuotaErrorKind.Network)
            is AuthException.Rejected ->
                if (requiresSignIn) RedeemOutcome.SignInAgain
                else RedeemOutcome.Failed(QuotaErrorKind.Unknown)
            is AuthException.NotSignedIn,
            is AuthException.SignInExpired,
            is AuthException.SignInFailed -> RedeemOutcome.SignInAgain
            is AuthException.InvalidResponse -> RedeemOutcome.Failed(QuotaErrorKind.Parse)
        }

    private sealed interface Credentials {
        data class Ready(val value: ProviderCredentials) : Credentials

        data class Missing(val outcome: RedeemOutcome) : Credentials
    }
}
