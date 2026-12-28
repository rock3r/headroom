package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.ResetRefresh
import kotlin.time.Instant
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch

/** The [ResetProvider] that the redeem sheet and [HeadroomAutoResets] both send through. */
internal class SettlingResets(
    private val sources: Sources,
    private val provider: ResetProvider,
    private val events: ResetEventLog,
    private val scope: CoroutineScope,
    private val clock: () -> Instant,
) {
    private val moves = sources.moves
    private val lock = SynchronizedObject()
    private val usedTimes = mutableMapOf<String, Instant>()

    fun of(account: Account): ResetProvider = Settling(account)

    /** When a reset of this account last worked, since Headroom started. */
    fun usedAt(accountId: String): Instant? = synchronized(lock) { usedTimes[accountId] }

    /**
     * Records a reset that worked and syncs its account once the provider has applied it, as the
     * Android app's `ResetCenter` does. A granted ask syncs at once, so "use it now" finds the
     * reset.
     */
    private inner class Settling(private val account: Account) : ResetProvider {
        override suspend fun availability(account: Account): ResetAvailability? =
            provider.availability(account)

        override suspend fun redeem(
            account: Account,
            poolId: String,
            attemptKey: ResetAttemptKey,
        ): RedeemOutcome {
            if (moves.isHeld(account.provider)) return RedeemOutcome.Cooldown
            // The history is part of it: a move must not miss a reset that was just used.
            return moves.gate.pass({ RedeemOutcome.Cooldown }) {
                val sentAt = firstSentAt(attemptKey)
                provider.redeem(account, poolId, attemptKey).also {
                    settle(poolId, attemptKey, sentAt, it)
                }
            }
        }

        override fun openAttempt(account: Account): ResetAttempt? = provider.openAttempt(account)

        override fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) {
            provider.closeAttempt(account, attemptKey)
        }

        /** An attempt that is sent again, or checked, used its reset the first time. */
        private fun firstSentAt(attemptKey: ResetAttemptKey): Instant =
            provider.openAttempt(account)?.takeIf { it.key == attemptKey.value }?.at ?: clock()

        override suspend fun check(
            account: Account,
            poolId: String,
            attemptKey: ResetAttemptKey,
        ): RedeemOutcome =
            moves.gate.pass({ RedeemOutcome.Unconfirmed }) {
                val sentAt = firstSentAt(attemptKey)
                provider.check(account, poolId, attemptKey).also {
                    settle(poolId, attemptKey, sentAt, it)
                }
            }

        override suspend fun askForMore(account: Account): AskOutcome {
            if (moves.isHeld(account.provider)) return AskOutcome.Throttled
            return moves.gate.pass({ AskOutcome.Throttled }) {
                provider.askForMore(account).also { outcome ->
                    if (outcome is AskOutcome.Granted) sources.refresh(account.id)
                }
            }
        }

        private suspend fun settle(
            poolId: String,
            attemptKey: ResetAttemptKey,
            sentAt: Instant,
            outcome: RedeemOutcome,
        ) {
            if (outcome !is RedeemOutcome.Success) return
            synchronized(lock) { usedTimes[account.id] = clock() }
            events.redeemed(account, poolId, attemptKey, sentAt)
            scope.launch {
                delay(ResetRefresh.DELAY)
                sources.refresh(account.id)
            }
        }
    }
}

/** The accounts after a sync of this one, or null when it did not bring new numbers. */
internal suspend fun Sources.syncedAccounts(
    accountId: String,
    clock: () -> Instant,
): List<AccountState>? {
    // The database keeps milliseconds.
    val syncedFrom = clock().toEpochMilliseconds()
    // The hub has a clock of its own.
    val isHub = isHub
    if (isHub && !syncOnHub(accountId)) return null
    if (!isHub) real.refresh(accountId)
    return resettable().takeIf { accounts ->
        val snapshot = accounts.firstOrNull { it.account.id == accountId }?.snapshot
        snapshot != null &&
            (isHub || snapshot.fetchedAt.toEpochMilliseconds() >= syncedFrom) &&
            !snapshot.resetsReadFailed
    }
}
