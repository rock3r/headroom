package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAttemptMemory
import dev.sebastiano.headroom.model.ResetDeadline
import dev.sebastiano.headroom.model.ResetGivenBack
import dev.sebastiano.headroom.model.ResetRefresh
import dev.sebastiano.headroom.model.ResetUsePolicy
import dev.sebastiano.headroom.model.UnusedReset
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

/** What became of one reset that was about to expire. */
public data class AutoResetUi(
    /** The same for every try of this reset. */
    val key: String,
    val accountId: String,
    /** The account, with its label when the user has several of the same provider. */
    val accountName: String,
    /**
     * An outcome of [RedeemUi.Finished], `notSynced` when no fresh sync showed that the reset is
     * still there, `busy` when the user has the account's sheet open, or `waiting` when the
     * provider asked to wait before the next try.
     */
    val outcome: String,
    /** True when the next run tries this reset again. */
    val isTriedAgain: Boolean,
    val expiresAtEpochSeconds: Long,
    /** How much of each limit was used, and is now given back. */
    val givenBack: List<ReturnedUi>,
)

public data class ReturnedUi(val label: String, val percent: Double)

/**
 * Uses resets by itself, right before they expire. It shares [redeem]'s attempts and its account in
 * use, so the user and Headroom never use the same reset twice. The rules are in [ResetUsePolicy].
 */
public class HeadroomAutoResets
internal constructor(
    private val sources: Sources,
    private val redeem: HeadroomRedeem,
    private val memory: ResetAttemptMemory,
    private val scope: CoroutineScope,
    private val clock: () -> Instant = Clock.System::now,
) {
    /** When a reset that failed may be tried again, by its first key. */
    private val retryTimes = mutableMapOf<String, Instant>()
    private val seenKeys = mutableListOf<String>()

    /** The account whose expiring reset is being used now, if any. */
    public val accountId: String?
        get() = redeem.automatic.value

    /** Calls [onChange] with [accountId], until [Watch.cancel]. */
    public fun watch(onChange: (String?) -> Unit): Watch = scope.watch(redeem.automatic, onChange)

    /**
     * Uses the resets that expire within [leadMinutes], one for each account. A use cannot be
     * undone, so each reset goes through these steps:
     * - The account syncs first. Only the very reset that was about to expire is used, and only
     *   when the new list still has it: never the one after it.
     * - [leadMinutes] is asked again right before the reset is used, so the user can still turn
     *   this off.
     * - A try that failed is sent again by the next run, after another such sync.
     * - A try whose answer was lost is only checked, never sent again.
     * - After a reset worked, the account's other resets wait until the numbers show it.
     *
     * A reset that cannot be used now, as the account is signed out or the user has its sheet open,
     * is in the results too, so the user can be told.
     *
     * [handled] holds the keys of the resets that are dealt with, for good or bad. Each result goes
     * to [onResult] at once: when it is not tried again, add its key to them and save them. Returns
     * them without the ones that expired.
     */
    public suspend fun useExpiring(
        leadMinutes: () -> Int,
        handled: List<String>,
        onResult: (AutoResetUi) -> Unit,
    ): List<String> =
        withContext(scope.coroutineContext.minusKey(Job)) {
            val done = handled.toMutableList()
            expiring(leadMinutes)
                .filterNot { reset -> done.any(reset::isKnownAs) || isSettling(reset.account) }
                .distinctBy { it.account.id }
                .forEach { reset ->
                    val result = useAutomatically(reset, leadMinutes) ?: return@forEach
                    onResult(result)
                    if (!result.isTriedAgain) done += result.key
                }
            done.filterNot(::isExpired)
        }

    private suspend fun useAutomatically(reset: UnusedReset, lead: () -> Int): AutoResetUi? {
        if (retryTimes[reset.stableKey()]?.let { it > clock() } == true) {
            return reset.result("waiting", isTriedAgain = true)
        }
        if (reset.needsSignIn) return reset.result("signInAgain", isTriedAgain = true)
        if (redeem.isInUse(reset.account.id)) return reset.result("busy", isTriedAgain = true)
        redeem.automatic.value = reset.account.id
        return try {
            useUnlessGone(reset, lead)
        } finally {
            redeem.automatic.value = null
        }
    }

    /** The numbers may not show the account's last reset yet. */
    private fun isSettling(account: Account): Boolean =
        redeem.settling.usedAt(account.id)?.let { clock() - it < USE_PAUSE } == true

    /** The first key of this reset, as its expiry can move a little from sync to sync. */
    private fun UnusedReset.stableKey(): String =
        seenKeys.firstOrNull(::isKnownAs) ?: key.also { seenKeys += it }

    private suspend fun expiring(leadMinutes: () -> Int): List<UnusedReset> {
        val accounts = sources.real.current()
        val lead = leadMinutes()
        return if (lead <= 0) emptyList()
        else ResetUsePolicy.expiring(accounts, lead.minutes, clock())
    }

    private suspend fun useUnlessGone(reset: UnusedReset, leadMinutes: () -> Int): AutoResetUi? {
        val accounts =
            sources.syncedAccounts(reset.account.id, clock)
                ?: return reset.result("notSynced", isTriedAgain = true)
        val current =
            expiring(leadMinutes).firstOrNull { it.isKnownAs(reset.key) && !it.needsSignIn }
                ?: return null
        val windows =
            accounts.first { it.account.id == reset.account.id }.snapshot?.windows.orEmpty()
        val given = windows.filter {
            it.kind in ResetGivenBack.measure(current.pool.scope, listOf(it), clock())
        }
        val deadline = ResetDeadline(current.expiresAt - ResetUsePolicy.MIN_LEFT_TO_SEND, clock)
        val outcome = withContext(deadline) { send(current.account, current.pool.id) }
        val retryAt = outcome.retryAt()
        if (retryAt != null) retryTimes[reset.stableKey()] = retryAt
        return reset.result(
            outcome = ResetsMapping.finished(outcome).outcome,
            isTriedAgain = retryAt != null && retryAt < reset.expiresAt,
            givenBack = given.map { ReturnedUi(it.label, it.usedPercent) },
        )
    }

    /** When to try again after an outcome that used nothing, or null when it is final. */
    private fun RedeemOutcome.retryAt(): Instant? =
        when (this) {
            is RedeemOutcome.Failed,
            RedeemOutcome.SignInAgain -> clock()
            is RedeemOutcome.RateLimited -> retryAfter ?: clock()
            RedeemOutcome.Cooldown -> clock() + USE_PAUSE
            else -> null
        }

    private suspend fun UnusedReset.result(
        outcome: String,
        isTriedAgain: Boolean,
        givenBack: List<ReturnedUi> = emptyList(),
    ): AutoResetUi {
        val accounts = sources.real.current()
        val state = accounts.firstOrNull { it.account.id == account.id }
        return AutoResetUi(
            key = stableKey(),
            accountId = account.id,
            accountName = state?.displayName(accounts) ?: account.provider.displayName,
            outcome = outcome,
            isTriedAgain = isTriedAgain,
            expiresAtEpochSeconds = expiresAt.epochSeconds,
            givenBack = givenBack,
        )
    }

    private suspend fun send(account: Account, poolId: String): RedeemOutcome {
        val key = memory.recall(account, poolId) ?: ResetAttemptKey.mint()
        memory.remember(account, poolId, key)
        val settling = redeem.settling.of(account)
        var outcome = settling.redeem(account, poolId, key)
        if (outcome == RedeemOutcome.Unconfirmed) {
            delay(ResetRefresh.DELAY)
            outcome = settling.check(account, poolId, key)
        }
        if (outcome.isSettled) memory.forget(account, poolId)
        return outcome
    }

    private fun isExpired(key: String): Boolean {
        val expiresAt = key.substringAfterLast('/').toLongOrNull()
        return expiresAt == null || expiresAt <= clock().toEpochMilliseconds()
    }

    private companion object {
        /** A provider's numbers can take a moment to show a reset. */
        val USE_PAUSE = 3.minutes
    }
}
