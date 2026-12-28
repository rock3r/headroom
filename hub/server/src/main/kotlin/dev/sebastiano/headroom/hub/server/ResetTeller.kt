package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveGivenBack
import dev.sebastiano.headroom.hub.protocol.LiveNoticeKind
import dev.sebastiano.headroom.hub.protocol.LiveNoticeReason
import dev.sebastiano.headroom.model.UnusedReset
import dev.sebastiano.headroom.model.isSameExpiryAs
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Decides what the user hears about the resets that the hub uses by itself. A try that fails is
 * repeated every minute, and most work the second time, so not each failure is worth a message. The
 * accounts have their turns at the same time, so each call waits for the one before it.
 */
internal class ResetTeller(
    private val dao: ResetAttemptDao,
    private val notices: HubNotices,
    private val list: suspend () -> List<HubAccount>,
    private val clock: Clock,
) {
    private class Failing(val reset: UnusedReset) {
        var count = 0
        var isSeen = true
    }

    private val turn = Mutex()
    private val failing = mutableListOf<Failing>()
    private val given = mutableMapOf<String, List<LiveGivenBack>>()

    /** The [attempt] worked, and this is what it did. */
    suspend fun gaveBack(attempt: ResetAttemptEntity, back: List<LiveGivenBack>) {
        turn.withLock { given[attempt.attemptKey] = back }
    }

    /** A try for this [reset] failed, and the next one must wait. */
    suspend fun waits(reset: UnusedReset) {
        turn.withLock { failing(reset).isSeen = true }
    }

    private fun failing(reset: UnusedReset): Failing =
        failing.find { it.reset.isKnownAs(reset.key) } ?: Failing(reset).also { failing += it }

    /** The hub could not use this reset now. */
    suspend fun failed(
        reset: UnusedReset,
        reason: LiveNoticeReason,
        isTriedAgain: Boolean = true,
    ) = turn.withLock {
        val tries = failing(reset)
        if (!isTriedAgain) {
            failing.remove(tries)
            return@withLock add(reset, LiveNoticeKind.ResetNotUsed, reason)
        }
        tries.count++
        tries.isSeen = true
        val isDue =
            tries.count >= ENOUGH ||
                reset.expiresAt - clock.now() < LAST_MINUTES ||
                reason == LiveNoticeReason.SignInAgain
        val isSaid =
            notices.all().any {
                it.kind == LiveNoticeKind.ResetNotUsed && it.isTriedAgain && it.isAbout(reset)
            }
        if (isDue && !isSaid) add(reset, LiveNoticeKind.ResetNotUsed, reason, isTriedAgain = true)
    }

    /**
     * Says what has become clear about one account. It goes by the saved attempts, so a hub that
     * stops right after a reset was used says so when it starts again.
     */
    suspend fun tell(accountId: String) = turn.withLock {
        val said = notices.all()
        val account = list().find { it.state.account.id == accountId }
        if (account != null) {
            dao.ofAccount(accountId)
                .filter { it.isAutomatic && !it.wasOverBefore && clock.now() - it.time < LATEST }
                .forEach { attempt ->
                    val kind = attempt.kind ?: return@forEach
                    val isSaid = said.any { it.kind == kind && it.isAbout(attempt) }
                    if (!isSaid) add(account, attempt, kind)
                }
        }
        sayLost(accountId)
    }

    private suspend fun sayLost(accountId: String) {
        val now = clock.now()
        val own = failing.filter { it.reset.account.id == accountId }
        val lost = own.filter { it.reset.expiresAt <= now }
        failing.removeAll(lost)
        // The user may have used it by hand in its last minutes.
        val used = dao.ofAccount(accountId).filter { it.state != LiveAttemptState.NotUsed }
        lost
            .filter { tries -> used.none { it.isFor(tries.reset) } }
            .forEach { add(it.reset, LiveNoticeKind.ResetLost, reason = null) }
        // One that nobody tries any more is gone, by the user's own hand for example. In the last
        // minutes, the hub does not try any.
        failing.removeAll(
            own.filter { !it.isSeen && it.reset.expiresAt - now >= LAST_MINUTES },
        )
        own.forEach { it.isSeen = false }
    }

    private val ResetAttemptEntity.kind: LiveNoticeKind?
        get() =
            when (state) {
                LiveAttemptState.Used -> LiveNoticeKind.ResetUsed
                LiveAttemptState.Unconfirmed -> LiveNoticeKind.ResetMayBeUsed
                else -> null
            }

    private suspend fun add(
        account: HubAccount,
        attempt: ResetAttemptEntity,
        kind: LiveNoticeKind,
    ) {
        failing.removeAll { it.reset.account.id == attempt.accountId && attempt.isFor(it.reset) }
        val back = given.remove(attempt.attemptKey).orEmpty()
        notices.add(
            NoticeEntity(
                at = clock.now().toEpochMilliseconds(),
                kind = kind,
                accountId = attempt.accountId,
                provider = attempt.provider,
                accountName = account.name,
                poolId = attempt.poolId,
                poolLabel = attempt.poolLabel,
                expiresAt = attempt.expiresAt ?: attempt.at,
                givenBack = HubJson.encodeToString(back),
            ),
        )
    }

    private suspend fun add(
        reset: UnusedReset,
        kind: LiveNoticeKind,
        reason: LiveNoticeReason?,
        isTriedAgain: Boolean = false,
    ) =
        notices.add(
            NoticeEntity(
                at = clock.now().toEpochMilliseconds(),
                kind = kind,
                accountId = reset.account.id,
                provider = reset.account.provider.id,
                accountName = reset.account.nickname ?: reset.account.label,
                poolId = reset.pool.id,
                poolLabel = reset.pool.label,
                expiresAt = reset.expiresAt.toEpochMilliseconds(),
                reason = reason,
                isTriedAgain = isTriedAgain,
            ),
        )

    private val HubAccount.name: String
        get() = state.account.nickname ?: state.account.label

    private val ResetAttemptEntity.time: Instant
        get() = Instant.fromEpochMilliseconds(changedAt)

    private fun NoticeEntity.isAbout(reset: UnusedReset) =
        accountId == reset.account.id &&
            poolId == reset.pool.id &&
            Instant.fromEpochMilliseconds(expiresAt).isSameExpiryAs(reset.expiresAt)

    private fun NoticeEntity.isAbout(attempt: ResetAttemptEntity) =
        accountId == attempt.accountId &&
            poolId == attempt.poolId &&
            expiresAt == (attempt.expiresAt ?: attempt.at)

    private companion object {
        const val ENOUGH = 3

        /** So close to its end there may be no other try. */
        val LAST_MINUTES = 3.minutes + 30.seconds

        /** Later, a message about an old attempt only confuses. */
        val LATEST = 1.days
    }
}
