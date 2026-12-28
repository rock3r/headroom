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
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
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
 * - An account that an app has moved here may need a look from the user before all of this.
 *
 * Each account has its own turn, so a slow provider cannot make the hub miss the reset of another.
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
                    coroutineScope {
                        val turns = mutableMapOf<String, Job>()
                        while (true) {
                            accounts
                                .list()
                                .map { it.state.account.id }
                                .filter { turns[it]?.isActive != true }
                                .forEach { turns[it] = launch { look(it) } }
                            delay(1.minutes)
                        }
                    }
                }
        }
    }

    private suspend fun look(id: String) {
        val account = accounts.list().filter { it.state.account.id == id && !it.needsCheck }
        if (leadMinutes > 0 && account.isNotEmpty()) {
            settleOwn(id)
            expiring(account).filter { canTry(it) }.take(1).forEach { use(it) }
        }
        teller.tell(id)
    }

    private fun expiring(all: List<HubAccount>): List<UnusedReset> {
        val lead = leadMinutes
        if (lead <= 0) return emptyList()
        val states = all.filter { it.canUseResets }.map { it.state }
        return ResetUsePolicy.expiring(states, lead.minutes, clock.now())
    }

    /** Whether the hub may try this reset now. */
    private suspend fun canTry(reset: UnusedReset): Boolean {
        val now = clock.now()
        val attempts = dao.ofAccount(reset.account.id)
        val isSettling = attempts.any {
            it.state == LiveAttemptState.Used && now - it.changed < USE_PAUSE
        }
        val nextTries = attempts.filter { it.isAutomatic && it.isFor(reset) }.map { it.nextTry }
        if (null in nextTries) return false
        val isWaiting = nextTries.any { it != null && it > now }
        if (isWaiting) teller.waits(reset)
        return !isWaiting && !isSettling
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
        // A move may have brought new attempts in the meantime.
        val attempt =
            resets.useByItself(id, current.pool, limitFor(current.expiresAt)) {
                !it.needsCheck && canTry(current)
            }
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
    private suspend fun settleOwn(id: String) {
        dao.ofAccount(id)
            .filter { it.isAutomatic && it.state == LiveAttemptState.Unconfirmed }
            .forEach { settle(it) }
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

/**
 * When another attempt for the same reset is possible, or null when there will be none: this one
 * has settled it, or the wait is longer than the reset lasts.
 */
private val ResetAttemptEntity.nextTry: Instant?
    get() =
        if (state != LiveAttemptState.NotUsed) null
        else
            when (answer) {
                LiveAttemptAnswer.NothingToReset,
                LiveAttemptAnswer.NoReset,
                LiveAttemptAnswer.NotEligible,
                LiveAttemptAnswer.TooLate -> null
                LiveAttemptAnswer.Cooldown -> waitUntil(changed + USE_PAUSE)
                else -> {
                    val retry = retryAt
                    if (retry == null) changed else waitUntil(Instant.fromEpochMilliseconds(retry))
                }
            }

private fun ResetAttemptEntity.waitUntil(time: Instant): Instant? {
    val expiry = expiry
    return time.takeIf { expiry == null || expiry - it >= ResetUsePolicy.MIN_LEFT }
}

/** The numbers of a provider can take a moment to show a reset. */
private val USE_PAUSE = 3.minutes
