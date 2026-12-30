package dev.sebastiano.headroom.model

import kotlin.jvm.JvmInline
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlin.uuid.Uuid

/**
 * Which limits a reset restores. A provider names them by window id ([windowIds], as Claude's
 * grants do), by kind of window ([kinds]), or not at all, and then a reset is shown as restoring
 * every limit of the account.
 */
public data class ResetScope(
    val kinds: Set<WindowKind>? = null,
    val windowIds: Set<String> = emptySet(),
) {
    /** True when the provider says which limits a reset restores. */
    val isKnown: Boolean
        get() = kinds != null || windowIds.isNotEmpty()

    /**
     * The [windowIds] to name to the user, in order. A reset of the whole week also lists its
     * parts, some of which Headroom shows nowhere, so [WEEKLY_LIMITS] then stands for all of them.
     */
    val namedWindowIds: List<String>
        get() {
            val weekly = windowIds.filter { id -> WEEKLY_PREFIXES.any(id::startsWith) }
            val isWholeWeek = WHOLE_WEEK in weekly && weekly.size > 1
            return if (isWholeWeek) (windowIds - weekly.toSet()).sorted() + WEEKLY_LIMITS
            else windowIds.sorted()
        }

    /** True when a reset of this scope restores the window [windowId] of [kind]. */
    public fun covers(windowId: String, kind: WindowKind): Boolean =
        when {
            windowIds.isNotEmpty() -> windowId in windowIds
            kinds != null -> kind in kinds
            else -> true
        }

    public companion object {
        /** In [namedWindowIds], the weekly limits of an account, all together. */
        public const val WEEKLY_LIMITS: String = "weekly_limits"

        private const val WHOLE_WEEK = "seven_day"
        private val WEEKLY_PREFIXES = listOf(WHOLE_WEEK, "weekly_scoped_")

        /** The provider does not say which limits a reset restores. */
        public val Unknown: ResetScope = ResetScope()

        public fun of(vararg kinds: WindowKind): ResetScope = ResetScope(kinds = kinds.toSet())

        public fun ofWindows(vararg ids: String): ResetScope = ResetScope(windowIds = ids.toSet())
    }
}

/**
 * True for the providers whose resets Headroom can use: Codex, Grok, Z.AI and Claude. Other
 * providers' resets are shown for information only, with no action.
 */
public fun Provider.canRedeemResets(): Boolean =
    when (this) {
        Provider.Codex,
        Provider.Grok,
        Provider.ZAi,
        Provider.Claude -> true
        else -> false
    }

/**
 * True when an attempt whose answer never came can be sent again. That is safe for Codex only: its
 * request names one credit, and the server answers a key it knows with `already_redeemed`. We do
 * not know for how long Claude and Z.AI remember a key, and Grok takes none.
 */
public fun Provider.canSendResetAgain(): Boolean = this == Provider.Codex

/** True when Headroom can find out later whether an attempt used its reset. */
public fun Provider.canCheckReset(): Boolean = this == Provider.Claude || this == Provider.Grok

/** Whether a pool's reset can be used now, and if not, why not. */
public enum class ResetPoolStatus {
    /** It can be used now. */
    Ready,
    /** It only works once a limit is reached, and none is reached now. */
    WaitingForLimit,
    /** It waits behind another pool: the provider only redeems one at a time, in its order. */
    Queued,
    /** The provider paused it. */
    Paused,
    /**
     * The provider does not allow it now, for a reason other than a limit: for example, it has not
     * started yet.
     */
    NotUsableYet,
}

/** When a reset may be used. Null on a pool means the provider does not say. */
public enum class ResetTiming {
    /** Only once a limit is reached. */
    AtLimit,
    /** At any time, even far from a limit. A reset used early is wasted, and cannot be undone. */
    AnyTime,
}

/**
 * One kind of reset an account holds: Z.AI's "5-hour limit" resets, or one of Claude's grants. Most
 * providers have a single pool. [expiries] lists when each reset expires, soonest first; it is
 * empty when the provider does not give expiry dates.
 */
public data class ResetPool(
    /** Stable identifier: what the provider needs to redeem from this pool. */
    val id: String,
    val label: String,
    val available: Int,
    val scope: ResetScope,
    val expiries: List<Instant> = emptyList(),
    /** How many resets the pool started with, when the provider says. */
    val total: Int? = null,
    val status: ResetPoolStatus = ResetPoolStatus.Ready,
    val timing: ResetTiming? = null,
) {
    /** When the reset that a redeem uses expires: the soonest one. Null when unknown. */
    val soonestExpiry: Instant?
        get() = expiries.minOrNull()

    /** True when a reset from this pool can be used right now. */
    val canUseNow: Boolean
        get() = available > 0 && status == ResetPoolStatus.Ready

    /**
     * True when the redeem sheet offers this pool: to use now, or to say why it cannot be used yet,
     * as for a reset that waits for a limit.
     */
    val isOffered: Boolean
        get() =
            available > 0 &&
                (status == ResetPoolStatus.Ready ||
                    status == ResetPoolStatus.WaitingForLimit ||
                    status == ResetPoolStatus.NotUsableYet)

    /**
     * True when a reset from this pool can be used although no limit it resets is used up. What is
     * left of them is then lost, so the redeem sheet warns. [usedPercents] is how much of each of
     * those limits is used.
     */
    public fun isEarly(usedPercents: List<Double>): Boolean =
        canUseNow && timing == ResetTiming.AnyTime && usedPercents.none { it >= MAX_PERCENT }
}

/** The resets one account can use now, and what else the provider offers. */
public data class ResetAvailability(
    val pools: List<ResetPool>,
    /**
     * True when the provider needs a separate sign-in before Headroom can see or use resets, as
     * Z.AI does. The pools are then unknown and empty.
     */
    val requiresSignIn: Boolean = false,
    /** True when the user can ask the provider for another reset, as Z.AI's reset cards. */
    val canAskForMore: Boolean = false,
    /** Why the account cannot have resets, in the provider's words. The pools are then empty. */
    val ineligibleReason: String? = null,
) {
    /** How many resets the account holds, over every pool that is not paused. */
    val total: Int
        get() = pools.filter { it.status != ResetPoolStatus.Paused }.sumOf { it.available }

    /**
     * How many resets the account can use now, or once it reaches a limit. A reset the provider
     * does not allow yet is not counted.
     */
    val availableNow: Int
        get() =
            pools
                .filter {
                    it.status == ResetPoolStatus.Ready ||
                        it.status == ResetPoolStatus.WaitingForLimit
                }
                .sumOf { it.available }

    /** How many resets wait behind the ones available now. */
    val queued: Int
        get() = pools.filter { it.status == ResetPoolStatus.Queued }.sumOf { it.available }

    /** The pools the redeem sheet offers: see [ResetPool.isOffered]. */
    val usablePools: List<ResetPool>
        get() = pools.filter { it.isOffered }

    public companion object {
        public val None: ResetAvailability = ResetAvailability(emptyList())
    }
}

/**
 * The idempotency key of one redeem attempt. It is minted when the user confirms, and saved with
 * the attempt: see [ResetAttempts].
 */
@JvmInline
public value class ResetAttemptKey(public val value: String) {
    public companion object {
        public fun mint(): ResetAttemptKey = ResetAttemptKey(Uuid.random().toString())
    }
}

/**
 * What a redeem did. Every provider's answer maps to one of these. [Success] used a reset,
 * [Unconfirmed] may have used one, and all the others used none.
 */
public sealed interface RedeemOutcome {
    /**
     * The limits were reset. [resetsLeft] is how many resets remain, when the provider says.
     * [replayed] is true when the provider said the key was already used, as Codex's
     * `already_redeemed` and Claude's `already_used`: an earlier try of the same attempt worked.
     */
    public data class Success(val resetsLeft: Int?, val replayed: Boolean = false) : RedeemOutcome

    /** Usage is already low, so the provider used no reset. */
    public data object NothingToReset : RedeemOutcome

    /** There was no reset left to use. */
    public data object NoCredit : RedeemOutcome

    /** Another reset of this account was just started, so nothing was used. */
    public data object Cooldown : RedeemOutcome

    /** The reset can no longer be used. Nothing was used. */
    public data object Ineligible : RedeemOutcome

    /**
     * The provider did not confirm the reset, so it may have been used. The attempt stays open, and
     * the account uses no other reset until it is settled or the user gives up on it.
     */
    public data object Unconfirmed : RedeemOutcome

    /** The provider asks the app to slow down (HTTP 429). Nothing was used. */
    public data class RateLimited(val retryAfter: Instant?) : RedeemOutcome

    /** The provider no longer accepts the sign-in (HTTP 401 or 403). */
    public data object SignInAgain : RedeemOutcome

    /** The attempt failed, and it is certain that nothing was used. */
    public data class Failed(val kind: QuotaErrorKind) : RedeemOutcome

    /** The account or its provider cannot use resets. */
    public data object Unsupported : RedeemOutcome

    /** True when trying the same again would not help. */
    public val isSettled: Boolean
        get() = this !is Failed && this !is RateLimited && this != Unconfirmed
}

/** The answer when the user asks the provider for another reset. */
public sealed interface AskOutcome {
    /** A reset was added, to the pool [poolId] when the provider says which. */
    public data class Granted(val poolId: String?) : AskOutcome

    /** None now. [retryAfter] is when asking again may work, when the provider says. */
    public data class NotYet(val retryAfter: Instant?) : AskOutcome

    /** The provider asks the app to slow down. */
    public data object Throttled : AskOutcome

    public data class Failed(val kind: QuotaErrorKind) : AskOutcome

    public data object Unsupported : AskOutcome
}

/** How the user can find out what an attempt did whose answer never came. */
public data class ResetSettling(
    /** It can be sent again, as that can only use the same reset. */
    val canSendAgain: Boolean,
    val canCheck: Boolean,
)

/**
 * Reads and redeems one provider's resets. The UI flow is the same for every provider: each one
 * only supplies its pools and its copy.
 */
public interface ResetProvider {
    /**
     * What one opening of the redeem sheet uses the resets of [account] with. It opens with the
     * resets that are [shown], so a provider can refuse to use one once they have changed.
     *
     * A class that is a ResetProvider `by` another one must override this, or the sheet goes past
     * it.
     */
    public fun forSheet(account: Account, shown: ResetAvailability): ResetProvider = this

    /** Why the last [redeem] of a sheet used nothing, when it was the hub and not the provider. */
    public val problem: HubResetProblem?
        get() = null

    /** The resets [account] can use, or null when its provider has no resets at all. */
    public suspend fun availability(account: Account): ResetAvailability?

    /**
     * Uses one reset of the pool [poolId]. With the key of the account's [openAttempt], it sends
     * that attempt again, for the same reset. With any other key it is refused while an attempt is
     * open.
     */
    public suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome

    /** The attempt of [account] whose answer never came, or null. */
    public fun openAttempt(account: Account): ResetAttempt? = null

    /** What can be done about the [openAttempt] of [account]. */
    public fun settling(account: Account): ResetSettling =
        ResetSettling(account.provider.canSendResetAgain(), account.provider.canCheckReset())

    /**
     * When a reset of this pool was used that the provider still shows, so that the number of
     * resets may be too high. Null when all is well.
     */
    public fun doubtfulUse(account: Account, poolId: String): Instant? = null

    /**
     * Gives up on an open attempt, so the account can use another reset. The one it was for may be
     * gone.
     */
    public fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) {}

    /**
     * Reads the status again after an [RedeemOutcome.Unconfirmed] attempt, and says what that
     * attempt did. It never sends the reset again.
     */
    public suspend fun check(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome = RedeemOutcome.Unconfirmed

    /** Asks the provider for another reset. Only runs when the user asks; it is never polled. */
    public suspend fun askForMore(account: Account): AskOutcome = AskOutcome.Unsupported
}

/** Why the hub used no reset, when that has nothing to do with the provider. */
public enum class HubResetProblem(public val id: String) {
    /** It cannot be found. */
    Away("hubAway"),

    /** The resets are not those that the user saw. */
    Changed("changed"),
}

/** How the app reads usage again after a reset works. The same for every provider. */
public object ResetRefresh {
    /**
     * How long to wait after a successful redeem before fetching the usage again. Providers take a
     * moment to apply a reset (Grok documents about two seconds), and a fetch that comes too early
     * reads the old usage.
     */
    public val DELAY: Duration = 2.seconds
}

/** A provider with no resets. Every provider without its own [ResetProvider] behaves like this. */
public object NoResets : ResetProvider {
    override suspend fun availability(account: Account): ResetAvailability? = null

    override suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome = RedeemOutcome.Unsupported
}

/** Sends each account to the [ResetProvider] of its provider, or to [NoResets]. */
public class ResetProviders(private val byProvider: Map<Provider, ResetProvider>) : ResetProvider {
    private fun of(account: Account): ResetProvider = byProvider[account.provider] ?: NoResets

    override suspend fun availability(account: Account): ResetAvailability? =
        of(account).availability(account)

    override suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome = of(account).redeem(account, poolId, attemptKey)

    override suspend fun check(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome = of(account).check(account, poolId, attemptKey)

    override fun openAttempt(account: Account): ResetAttempt? = of(account).openAttempt(account)

    override fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) {
        of(account).closeAttempt(account, attemptKey)
    }

    override suspend fun askForMore(account: Account): AskOutcome = of(account).askForMore(account)
}
