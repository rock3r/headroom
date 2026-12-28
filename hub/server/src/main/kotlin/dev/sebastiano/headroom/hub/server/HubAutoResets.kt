package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveGivenBack
import dev.sebastiano.headroom.hub.protocol.LiveNoticeReason
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.model.ResetGivenBack
import dev.sebastiano.headroom.model.ResetRefresh
import dev.sebastiano.headroom.model.ResetUsePolicy
import dev.sebastiano.headroom.model.UnusedReset
import dev.sebastiano.headroom.model.isSameExpiryAs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Uses resets by itself, right before they expire, when the owner wants that. A use cannot be
 * undone, so each reset goes through these steps:
 * - The account syncs first. Only the very reset that was about to expire is used, and only when
 *   the new list still has it.
 * - An opportunity is a pool and the time when its next resets expire. The attempt says which one
 *   it is for, and is saved before anything is sent. A new attempt for the same opportunity is
 *   possible only when the ones before it used nothing.
 * - An attempt whose answer got lost is settled first.
 */
internal class HubAutoResets(
    private val dao: ResetAttemptDao,
    private val resets: HubResets,
    private val accounts: ResetAccounts,
    private val settings: StateFlow<LiveSettings>,
    private val teller: ResetTeller,
    private val clock: Clock,
) {
    private val leadMinutes: Int
        get() = settings.value.useResetsMinutes

    /** Looks once a minute, and at once after a change of the setting. */
    fun start(scope: CoroutineScope) {
        scope.launch {
            settings
                .map { it.useResetsMinutes }
                .distinctUntilChanged()
                .collectLatest {
                    while (true) {
                        look()
                        delay(1.minutes)
                    }
                }
        }
    }

    suspend fun look() {
        if (leadMinutes > 0) {
            settleOwn()
            expiring(accounts.list())
                .filterNot { isDone(it) }
                .distinctBy { it.account.id }
                .forEach { use(it) }
        }
        teller.tell()
    }

    private fun expiring(all: List<HubAccount>): List<UnusedReset> {
        val lead = leadMinutes
        if (lead <= 0) return emptyList()
        val states = all.filter { it.canUseResets }.map { it.state }
        return ResetUsePolicy.expiring(states, lead.minutes, clock.now())
    }

    /** Whether the hub must not try this reset now. */
    private suspend fun isDone(reset: UnusedReset): Boolean {
        val now = clock.now()
        val attempts = dao.ofAccount(reset.account.id)
        val isSettling = attempts.any {
            it.state == LiveAttemptState.Used && now - it.changed < USE_PAUSE
        }
        return isSettling ||
            attempts
                .filter { it.isAutomatic && it.isFor(reset) }
                .any { it.nextTry?.let { next -> next > now } ?: true }
    }

    private suspend fun use(reset: UnusedReset) {
        val id = reset.account.id
        if (reset.needsSignIn) return teller.failed(reset, LiveNoticeReason.SignInAgain)
        val open = dao.ofAccount(id).find { it.isOpen }
        if (open != null) {
            // It is only read: sending it again could use a reset that nobody asks for any more.
            val isUsed = check(open)?.state == LiveAttemptState.Used
            return if (isUsed) Unit else teller.failed(reset, LiveNoticeReason.Blocked)
        }
        val asked = clock.now()
        accounts.refresh(id)
        val account = accounts.list().find { it.state.account.id == id } ?: return
        if (!account.isSyncedSince(asked)) {
            return teller.failed(reset, LiveNoticeReason.NotSynced)
        }
        val current =
            expiring(listOf(account)).find { it.isKnownAs(reset.key) && !it.needsSignIn } ?: return
        val attempt = resets.useByItself(id, current.pool, limitFor(current.expiresAt))
        when (attempt?.state) {
            null -> teller.failed(reset, LiveNoticeReason.Blocked)
            LiveAttemptState.Used -> teller.gaveBack(attempt, account.givenBackBy(current))
            LiveAttemptState.NotUsed -> notUsed(reset, attempt)
            else -> {
                delay(ResetRefresh.DELAY)
                settle(attempt)
            }
        }
    }

    private suspend fun notUsed(reset: UnusedReset, attempt: ResetAttemptEntity) {
        val reason =
            when (attempt.answer) {
                // Nothing is lost, or the numbers were old. A null means that the user turned it
                // off.
                null,
                LiveAttemptAnswer.Changed,
                LiveAttemptAnswer.NothingToReset,
                LiveAttemptAnswer.NoReset -> return
                LiveAttemptAnswer.SignInAgain -> LiveNoticeReason.SignInAgain
                LiveAttemptAnswer.NoClock -> LiveNoticeReason.NoClock
                LiveAttemptAnswer.NotEligible -> LiveNoticeReason.NotEligible
                else -> LiveNoticeReason.Unknown
            }
        teller.failed(reset, reason, isTriedAgain = attempt.nextTry != null)
    }

    /** Settles its own attempts whose answer got lost, until their reset expires. */
    private suspend fun settleOwn() {
        accounts.list().forEach { account ->
            dao.ofAccount(account.state.account.id)
                .filter { it.isAutomatic && it.state == LiveAttemptState.Unconfirmed }
                .forEach { settle(it) }
        }
    }

    /** With the same key, the provider uses the same reset, or none. */
    private suspend fun settle(attempt: ResetAttemptEntity) {
        val expiry = attempt.expiry ?: return
        val isInTime = expiry - clock.now() >= ResetUsePolicy.MIN_LEFT
        if (LiveAttemptAction.RETRY in attempt.actions && isInTime) {
            val (id, key) = attempt.accountId to attempt.attemptKey
            resets.settle(id, key, LiveAttemptAction.RETRY, limitFor(expiry))
        } else {
            check(attempt)
        }
    }

    private suspend fun check(attempt: ResetAttemptEntity): ResetAttemptEntity? {
        if (LiveAttemptAction.CHECK !in attempt.actions) return null
        val reply = resets.settle(attempt.accountId, attempt.attemptKey, LiveAttemptAction.CHECK)
        return (reply as? ResetReply.Attempt)?.attempt
    }

    private fun limitFor(expiresAt: Instant) =
        SendLimit(expiresAt, clock, isWanted = { leadMinutes > 0 })

    private fun HubAccount.isSyncedSince(time: Instant): Boolean {
        val snapshot = state.snapshot
        return state.lastError == null &&
            snapshot != null &&
            snapshot.fetchedAt >= time &&
            !snapshot.resetsReadFailed
    }

    private fun HubAccount.givenBackBy(reset: UnusedReset): List<LiveGivenBack> =
        state.snapshot
            ?.windows
            .orEmpty()
            .filter {
                it.kind in ResetGivenBack.measure(reset.pool.scope, listOf(it), clock.now())
            }
            .map { LiveGivenBack(it.label, it.usedPercent) }
}

private val ResetAttemptEntity.changed: Instant
    get() = Instant.fromEpochMilliseconds(changedAt)

internal fun ResetAttemptEntity.isFor(reset: UnusedReset): Boolean =
    poolId == reset.pool.id && expiry?.isSameExpiryAs(reset.expiresAt) == true

/** When another attempt for the same reset is possible, or null when this one has settled it. */
private val ResetAttemptEntity.nextTry: Instant?
    get() =
        if (state != LiveAttemptState.NotUsed) null
        else
            when (answer) {
                LiveAttemptAnswer.NothingToReset,
                LiveAttemptAnswer.NoReset,
                LiveAttemptAnswer.NotEligible,
                LiveAttemptAnswer.TooLate -> null
                LiveAttemptAnswer.Cooldown -> changed + USE_PAUSE
                else -> retryAt?.let(Instant::fromEpochMilliseconds) ?: changed
            }

/** The numbers of a provider can take a moment to show a reset. */
private val USE_PAUSE = 3.minutes
