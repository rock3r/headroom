package dev.sebastiano.headroom.model

import kotlin.time.Instant
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Why the redeem sheet opened: to use a reset, or to ask the provider for one. */
public enum class RedeemIntent {
    Use,
    AskForMore,
}

/** One step of the redeem sheet. Every provider goes through the same steps. */
public sealed interface RedeemStep {
    /** More than one pool has resets: the user picks which limit to reset. */
    public data class ChoosePool(val pools: List<ResetPool>) : RedeemStep

    /**
     * The user confirms the reset. [canGoBack] returns to the choice of pool. With
     * [mayHaveUsedOne], the last attempt was never confirmed, so this could be a second reset. With
     * [usedAt], a reset was used then that the provider still shows, so this could be one more than
     * the user wants.
     */
    public data class Confirm(
        val pool: ResetPool,
        val canGoBack: Boolean,
        val mayHaveUsedOne: Boolean = false,
        val usedAt: Instant? = null,
    ) : RedeemStep

    /** The provider is resetting. The sheet cannot be closed now. */
    public data class Resetting(val pool: ResetPool) : RedeemStep

    /** The app reads the status of an unconfirmed attempt. The sheet cannot be closed now. */
    public data class Checking(val pool: ResetPool) : RedeemStep

    public data class Finished(
        val pool: ResetPool?,
        val outcome: RedeemOutcome,
        /** Nothing was used, or the same attempt can safely be sent again. */
        val canTryAgain: Boolean =
            outcome is RedeemOutcome.Failed || outcome is RedeemOutcome.RateLimited,
        /** Headroom can find out what an unconfirmed attempt did. */
        val canCheckAgain: Boolean = false,
    ) : RedeemStep {
        /** The user can give up on an unconfirmed attempt, and use another reset. */
        val canUseAnother: Boolean
            get() = outcome == RedeemOutcome.Unconfirmed
    }

    /** The app is asking the provider for another reset. The sheet cannot be closed now. */
    public data object Asking : RedeemStep

    public data class Answered(val answer: AskOutcome) : RedeemStep

    /** The provider needs its own sign-in before resets can be seen or used. */
    public data object SignInRequired : RedeemStep
}

/**
 * The state of one redeem sheet, for one [account]. The [provider] saves each attempt before it
 * sends it. When the account has one whose answer never came, the sheet starts there: the user can
 * check it, send it again where that is safe, or give up on it and use another reset.
 *
 * The calls are not meant to overlap: the sheet offers no action while [busy].
 */
public class RedeemSession(
    private val account: Account,
    private var availability: ResetAvailability,
    private val provider: ResetProvider,
    private val intent: RedeemIntent = RedeemIntent.Use,
    private val mintKey: () -> ResetAttemptKey = ResetAttemptKey::mint,
) {
    /** The open attempt that the next confirmation gives up on. */
    private var givingUpOn: ResetAttemptKey? = null

    /** The key of the attempt in progress, or of the last unsettled one; null before a confirm. */
    public var attemptKey: ResetAttemptKey? = null
        private set

    private val state = MutableStateFlow(firstStep())

    public val step: StateFlow<RedeemStep> = state.asStateFlow()

    /** True while the provider is working: the sheet must not be dismissed. */
    public val busy: Boolean
        get() =
            state.value.let {
                it is RedeemStep.Resetting || it is RedeemStep.Checking || it is RedeemStep.Asking
            }

    /** Runs the first action of an ask. It does nothing for a session that uses a reset. */
    public suspend fun start() {
        if (state.value == RedeemStep.Asking) ask()
    }

    public fun choose(poolId: String) {
        if (state.value !is RedeemStep.ChoosePool && state.value !is RedeemStep.Confirm) return
        val pool = availability.usablePools.firstOrNull { it.id == poolId } ?: return
        state.value = confirmation(pool, canGoBack = availability.usablePools.size > 1)
    }

    /** From the confirmation, back to the choice of pool. */
    public fun back() {
        val current = state.value
        if (current is RedeemStep.Confirm && current.canGoBack) {
            state.value = RedeemStep.ChoosePool(availability.usablePools)
        }
    }

    /** Uses a reset from the pool being confirmed, when it can be used now. */
    public suspend fun confirm() {
        val pool = (state.value as? RedeemStep.Confirm)?.pool?.takeIf { it.canUseNow } ?: return
        givingUpOn?.let { provider.closeAttempt(account, it) }
        givingUpOn = null
        redeem(pool, mintKey())
    }

    /**
     * After an attempt that used nothing, starts a new one. An unconfirmed attempt is sent again as
     * it is, where the provider makes that safe.
     */
    public suspend fun tryAgain() {
        val finished = state.value as? RedeemStep.Finished ?: return
        val pool = finished.pool?.takeIf { finished.canTryAgain } ?: return
        if (finished.outcome != RedeemOutcome.Unconfirmed) return redeem(pool, mintKey())
        // Once the attempt has ended, its key would use the next reset.
        val open = provider.openAttempt(account)?.takeIf { it.key == attemptKey?.value }
        if (open == null)
            state.value = provider.settling(account).unconfirmed(pool, isKnown = false)
        else redeem(pool, ResetAttemptKey(open.key))
    }

    /** Reads what an unconfirmed attempt did, with its key. It never sends the reset again. */
    public suspend fun checkAgain() {
        val finished = state.value as? RedeemStep.Finished ?: return
        val pool = finished.pool?.takeIf { finished.canCheckAgain } ?: return
        val key = attemptKey ?: return
        state.value = RedeemStep.Checking(pool)
        settle(pool, provider.check(account, pool.id, key))
    }

    /**
     * Goes on to another reset although the last attempt was never confirmed. That attempt is only
     * given up on when the user confirms.
     */
    public suspend fun useAnother() {
        val finished = state.value as? RedeemStep.Finished ?: return
        if (!finished.canUseAnother) return
        provider.availability(account)?.let { availability = it }
        givingUpOn = attemptKey
        state.value = firstUseStep()
    }

    /** Asks the provider for another reset. */
    public suspend fun ask() {
        state.value = RedeemStep.Asking
        state.value = RedeemStep.Answered(provider.askForMore(account))
    }

    /** After a granted reset, reads the resets again and goes on to use one. */
    public suspend fun useNow() {
        provider.availability(account)?.let { availability = it }
        attemptKey = null
        state.value = openAttempt() ?: firstUseStep()
    }

    private suspend fun redeem(pool: ResetPool, key: ResetAttemptKey) {
        attemptKey = key
        state.value = RedeemStep.Resetting(pool)
        settle(pool, provider.redeem(account, pool.id, key))
    }

    private fun settle(pool: ResetPool, outcome: RedeemOutcome) {
        state.value =
            if (outcome == RedeemOutcome.Unconfirmed)
                openAttempt() ?: provider.settling(account).unconfirmed(pool, isKnown = false)
            else RedeemStep.Finished(pool, outcome)
    }

    /** The step for the attempt whose answer never came, if the account has one. */
    private fun openAttempt(): RedeemStep? {
        val open = provider.openAttempt(account) ?: return null
        attemptKey = ResetAttemptKey(open.key)
        return provider
            .settling(account)
            .unconfirmed(availability.poolOf(open), isKnown = open.target != null)
    }

    private fun confirmation(pool: ResetPool, canGoBack: Boolean) =
        RedeemStep.Confirm(
            pool,
            canGoBack,
            mayHaveUsedOne = givingUpOn != null,
            usedAt = provider.doubtfulUse(account, pool.id),
        )

    private fun firstStep(): RedeemStep =
        when {
            availability.requiresSignIn -> RedeemStep.SignInRequired
            intent == RedeemIntent.AskForMore -> RedeemStep.Asking
            else -> openAttempt() ?: firstUseStep()
        }

    private fun firstUseStep(): RedeemStep {
        val pools = availability.usablePools
        return when (pools.size) {
            0 -> RedeemStep.Finished(availability.pools.firstOrNull(), RedeemOutcome.NoCredit)
            1 -> confirmation(pools.single(), canGoBack = false)
            else -> RedeemStep.ChoosePool(pools)
        }
    }
}

/** With [isKnown] false, nothing can be sent or checked any more. */
private fun ResetSettling.unconfirmed(pool: ResetPool, isKnown: Boolean) =
    RedeemStep.Finished(
        pool,
        RedeemOutcome.Unconfirmed,
        canTryAgain = isKnown && canSendAgain,
        canCheckAgain = isKnown && canCheck,
    )
