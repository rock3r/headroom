package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetDeadline
import dev.sebastiano.headroom.model.ResetGivenBack
import dev.sebastiano.headroom.model.ResetRefresh
import dev.sebastiano.headroom.model.ResetUsePolicy
import dev.sebastiano.headroom.model.UnusedReset
import dev.sebastiano.headroom.model.canSendResetAgain
import dev.sebastiano.headroom.model.displayName
import dev.sebastiano.headroom.model.isSameExpiryAs
import dev.sebastiano.headroom.model.poolOf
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
     * still there, `busy` when the user has the account's sheet open, `waiting` when the provider
     * asked to wait before the next try, or `blocked` when nobody knows yet what an earlier attempt
     * of this account did.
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
     * - A try that used nothing is followed by another one in the next run, after another such
     *   sync.
     * - A try whose answer was lost is only checked, never sent again, except for Codex, where the
     *   same key can only use the same reset. Until it is settled, the account's other resets are
     *   not used.
     * - An attempt of its own that is still open when its reset left the list is settled too: it
     *   may have worked, and the user must hear about it.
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
            // A hub does this for its accounts itself.
            if (sources.isHub) return@withContext handled
            val done = handled.toMutableList()
            val said = mutableListOf<String>()
            suspend fun List<UnusedReset>.forEachDue(use: suspend (UnusedReset) -> AutoResetUi?) =
                filterNot { reset ->
                    (done + said).any(reset::isKnownAs) || isSettling(reset.account)
                }
                .distinctBy { it.account.id }
                .forEach { reset ->
                    val result = unlessBusy(reset, use) ?: return@forEach
                    onResult(result)
                    said += result.key
                    if (!result.isTriedAgain) done += result.key
                }
            expiring(leadMinutes).forEachDue { useUnlessGone(it, leadMinutes) }
            leftOpen(leadMinutes).forEachDue(::settleOwn)
            done.filterNot { isExpired(it, clock()) }
        }

    private suspend fun unlessBusy(
        reset: UnusedReset,
        use: suspend (UnusedReset) -> AutoResetUi?,
    ): AutoResetUi? {
        if (retryTimes[reset.stableKey()]?.let { it > clock() } == true) {
            return reset.result("waiting", isTriedAgain = true)
        }
        if (reset.needsSignIn) return reset.result("signInAgain", isTriedAgain = true)
        if (redeem.isInUse(reset.account.id)) return reset.result("busy", isTriedAgain = true)
        redeem.automatic.value = reset.account.id
        return try {
            use(reset)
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
        val accounts = sources.resettable()
        val lead = leadMinutes()
        return if (lead <= 0) emptyList()
        else ResetUsePolicy.expiring(accounts, lead.minutes, clock())
    }

    /**
     * The resets of its own attempts that are still open, also when no list shows them any more.
     */
    private suspend fun leftOpen(leadMinutes: () -> Int): List<UnusedReset> {
        val accounts = sources.resettable()
        if (leadMinutes() <= 0) return emptyList()
        return accounts.mapNotNull { state ->
            val open = openAttempt(state.account)?.takeIf { it.isAutomatic }
            open?.target?.expiresAt?.let {
                val pool = state.snapshot?.resets.poolOf(open)
                UnusedReset(state.account, pool, it, state.isSignInExpired)
            }
        }
    }

    private fun openAttempt(account: Account): ResetAttempt? =
        redeem.settling.of(account).openAttempt(account)

    /** Settles the open attempt for [reset]. It never starts a new one. */
    private suspend fun settleOwn(reset: UnusedReset): AutoResetUi? {
        val open = openAttempt(reset.account)?.takeIf { it.isFor(reset) } ?: return null
        return reset.sent(open, givenBack = emptyList())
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
        val open = openAttempt(reset.account)
        if (open != null && !open.isFor(current)) return settleOther(reset, open)
        return current.sent(open, given.map { ReturnedUi(it.label, it.usedPercent) })
    }

    /** Sends this reset, or settles the [open] attempt for it, in time. */
    private suspend fun UnusedReset.sent(
        open: ResetAttempt?,
        givenBack: List<ReturnedUi>,
    ): AutoResetUi {
        val deadline =
            ResetDeadline(
                at = expiresAt - ResetUsePolicy.MIN_LEFT_TO_SEND,
                resetExpiresAt = expiresAt,
                now = clock,
            )
        val outcome = withContext(deadline) { send(account, pool.id, open) }
        val retryAt = outcome.retryAt(account.provider, clock())
        if (retryAt != null) retryTimes[stableKey()] = retryAt
        return result(
            outcome = ResetsMapping.outcomeId(outcome),
            isTriedAgain = retryAt != null && retryAt < expiresAt,
            givenBack = givenBack,
        )
    }

    private suspend fun UnusedReset.result(
        outcome: String,
        isTriedAgain: Boolean,
        givenBack: List<ReturnedUi> = emptyList(),
    ): AutoResetUi {
        val accounts = sources.resettable()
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

    /** With an [open] attempt for the same reset, it only settles that one. */
    private suspend fun send(
        account: Account,
        poolId: String,
        open: ResetAttempt?,
    ): RedeemOutcome {
        if (open != null) return settle(account, poolId, ResetAttemptKey(open.key))
        val key = ResetAttemptKey.mint()
        val outcome = redeem.settling.of(account).redeem(account, poolId, key)
        if (outcome != RedeemOutcome.Unconfirmed) return outcome
        delay(ResetRefresh.DELAY)
        return settle(account, poolId, key)
    }

    /** Codex uses one reset for one key, however often it is sent. The others are only read. */
    private suspend fun settle(
        account: Account,
        poolId: String,
        key: ResetAttemptKey,
    ): RedeemOutcome {
        val settling = redeem.settling.of(account)
        return if (account.provider.canSendResetAgain()) settling.redeem(account, poolId, key)
        else settling.check(account, poolId, key)
    }

    /**
     * An earlier attempt for another reset must be settled before this one is used. It is only
     * read, even for Codex: sending it again could use a reset that nobody asks for any more.
     */
    private suspend fun settleOther(reset: UnusedReset, open: ResetAttempt): AutoResetUi {
        val settling = redeem.settling.of(reset.account)
        val outcome = settling.check(reset.account, open.poolId, ResetAttemptKey(open.key))
        // Once it is settled, the next run goes on, when the numbers show what it gave back.
        val result = if (outcome is RedeemOutcome.Success) "waiting" else "blocked"
        return reset.result(result, isTriedAgain = true)
    }
}

/** A provider's numbers can take a moment to show a reset. */
private val USE_PAUSE = 3.minutes

/** When to try again after an outcome that settled nothing, or null when it is final. */
private fun RedeemOutcome.retryAt(provider: Provider, now: Instant): Instant? =
    when (this) {
        is RedeemOutcome.Failed,
        RedeemOutcome.SignInAgain -> now
        is RedeemOutcome.RateLimited -> retryAfter ?: now
        RedeemOutcome.Cooldown -> now + USE_PAUSE
        RedeemOutcome.Unconfirmed -> now.takeIf { provider.canSendResetAgain() }
        else -> null
    }

private fun ResetAttempt.isFor(reset: UnusedReset): Boolean =
    poolId == reset.pool.id && target?.expiresAt?.isSameExpiryAs(reset.expiresAt) == true

/** [key] is a key of a reset, which ends with its expiry. */
private fun isExpired(key: String, now: Instant): Boolean {
    val expiresAt = key.substringAfterLast('/').toLongOrNull()
    return expiresAt == null || expiresAt <= now.toEpochMilliseconds()
}
