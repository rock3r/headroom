package dev.sebastiano.headroom.model

import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** A reset that is lost unless it is used by [expiresAt], and that would give something back. */
public data class UnusedReset(
    val account: Account,
    val pool: ResetPool,
    val expiresAt: Instant,
    /** The account is signed out, so nothing can use the reset until the user signs in again. */
    val needsSignIn: Boolean = false,
) {
    val key: String
        get() = "${account.id}/${pool.id}/${expiresAt.toEpochMilliseconds()}"

    /**
     * True when [key] stands for this reset. Two resets of a pool that expire together count as
     * one: it is better to lose the second than to use two by mistake.
     */
    public fun isKnownAs(key: String): Boolean {
        val expiry = key.substringAfterLast('/').toLongOrNull() ?: return false
        return key.substringBeforeLast('/') == this.key.substringBeforeLast('/') &&
            Instant.fromEpochMilliseconds(expiry).isSameExpiryAs(expiresAt)
    }
}

/** Some providers give the time left, so the moment differs a little from sync to sync. */
public fun Instant.isSameExpiryAs(other: Instant): Boolean =
    (this - other).absoluteValue < SAME_EXPIRY

private val SAME_EXPIRY = 1.minutes

/** A limit ran out, and a reset from [pool] would let the user go on. */
public data class ResetOffer(
    val account: Account,
    val pool: ResetPool,
    /** The limits that are used up and that the reset gives back. */
    val restored: List<QuotaWindow>,
    /** The limits that stay used up after the reset, such as the one of a single model. */
    val stillOut: List<QuotaWindow>,
    /** When the [restored] limits are all back without a reset, when the provider says. */
    val backAt: Instant?,
) {
    /** Stays the same for as long as the same limits are used up, so it is offered once. */
    val key: String
        get() = "${account.id}/${restored.map { it.id }.sorted().joinToString("+")}"
}

/**
 * Decides when Headroom uses a reset by itself, and when it offers one. A reset is worth something
 * and cannot be given back, so both only answer when the reset clearly helps.
 */
public object ResetUsePolicy {
    /**
     * Headroom never sends a reset by itself with less than this left before it expires. A redeem
     * takes the reset that expires first, so one that arrives too late would use the next reset
     * instead. See [ResetDeadline].
     */
    public val MIN_LEFT_TO_SEND: Duration = 1.minutes

    /** With less than this left it does not start, as the calls before the send take time. */
    public val MIN_LEFT: Duration = 2.minutes

    /** A limit that is back within this time is not worth a reset. */
    public val MIN_WAIT: Duration = 15.minutes

    /**
     * The resets that expire within [lead] and that a redeem would use now, soonest first. A reset
     * that would give nothing back is left out: using it would do nothing. One that needs a sign-in
     * first is there, so the user can be told.
     */
    public fun expiring(
        accounts: List<AccountState>,
        lead: Duration,
        now: Instant,
    ): List<UnusedReset> =
        accounts
            .flatMap { state ->
                state.redeemablePools().mapNotNull { pool ->
                    // A redeem takes the reset that expires first.
                    val expiresAt = pool.soonestExpiry ?: return@mapNotNull null
                    val isDue = expiresAt - now in MIN_LEFT..lead
                    UnusedReset(state.account, pool, expiresAt, state.isSignInExpired).takeIf {
                        isDue && state.givesSomethingBack(pool.scope, now)
                    }
                }
            }
            .sortedBy { it.expiresAt }

    /**
     * The accounts that ran out of a limit and hold a reset that lets the user go on. An account
     * whose last sync failed gets no offer: another limit may have run out since.
     */
    public fun offers(accounts: List<AccountState>, now: Instant): List<ResetOffer> =
        accounts
            .filter { it.lastError == null && it.snapshot?.resetsReadFailed == false }
            .mapNotNull { state ->
                state
                    .redeemablePools()
                    .sortedBy { it.soonestExpiry ?: Instant.DISTANT_FUTURE }
                    .firstNotNullOfOrNull { state.offer(it, now) }
            }

    /**
     * Whether the limits of the [ResetOffer.key] may still be used up, so that a sync that fails or
     * a number that moves by a percent does not make the same offer twice.
     */
    public fun isStillOut(offerKey: String, accounts: List<AccountState>, now: Instant): Boolean =
        accounts.any { state ->
            val ids = offerKey.removePrefix("${state.account.id}/")
            ids != offerKey &&
                (state.lastError != null ||
                    state.snapshot?.windows.orEmpty().any {
                        it.id in ids.split('+') &&
                            it.usedPercent >= NEARLY_OUT &&
                            (it.resetsAt?.let { at -> at > now } ?: true)
                    })
        }

    /**
     * A reset helps when it gives back every limit of the whole account that is used up. When only
     * limits of single models are, it must name one of them: a provider that names kinds of limits
     * means those of the whole account. So a reset for one model is never offered to a user whose
     * account is out, as it would be spent for nothing.
     */
    private fun AccountState.offer(pool: ResetPool, now: Instant): ResetOffer? {
        if (!pool.scope.isKnown) return null
        val out = snapshot?.windows.orEmpty().filter { it.isUsedUp(now) }
        val (ofAccount, ofModels) = out.partition { it.isOfWholeAccount(account.provider) }
        fun names(window: QuotaWindow) = window.id in pool.scope.windowIds
        val restored =
            ofAccount.filter { pool.scope.covers(it.id, it.kind) } + ofModels.filter(::names)
        if (restored.isEmpty() || !restored.containsAll(ofAccount)) return null
        val backAt =
            restored
                .map { it.resetsAt }
                .let { times -> if (null in times) null else times.filterNotNull().maxOrNull() }
        if (backAt != null && backAt - now < MIN_WAIT) return null
        return ResetOffer(account, pool, restored, out - restored.toSet(), backAt)
    }

    private fun AccountState.redeemablePools(): List<ResetPool> =
        if (!canUseResets || !account.provider.canRedeemResets()) emptyList()
        else snapshot?.resets?.pools.orEmpty().filter { it.canUseNow }

    /** True too when the reset only names limits that Headroom does not see. */
    private fun AccountState.givesSomethingBack(scope: ResetScope, now: Instant): Boolean {
        val back = ResetGivenBack.measure(scope, snapshot?.windows.orEmpty(), now)
        return back.isEmpty() || back.values.any { it > 0.0 }
    }

    private fun QuotaWindow.isUsedUp(now: Instant): Boolean =
        !isInformational &&
            !isUnlimited &&
            usedPercent >= MAX_PERCENT &&
            (resetsAt?.let { it > now } ?: true)

    /** False for a limit of one model or feature: the account still works when it is used up. */
    private fun QuotaWindow.isOfWholeAccount(provider: Provider): Boolean =
        !isSecondary &&
            when (provider) {
                // A limit with a new name counts too, so no reset is offered that may not help.
                Provider.Claude -> CLAUDE_MODEL_PREFIXES.none(id::startsWith)
                // The limits of an extra model or feature start with its name: "spark:primary".
                Provider.Codex -> ':' !in id
                // Z.AI's monthly limit is for its web tools.
                Provider.ZAi -> kind == WindowKind.Session || kind == WindowKind.Weekly
                else -> true
            }

    private const val NEARLY_OUT = 90.0
    private val CLAUDE_MODEL_PREFIXES = listOf("seven_day_", "weekly_scoped_")
}
