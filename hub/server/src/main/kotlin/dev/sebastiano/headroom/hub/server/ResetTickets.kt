package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetTarget
import dev.sebastiano.headroom.model.canCheckReset
import dev.sebastiano.headroom.model.canRedeemResets
import dev.sebastiano.headroom.model.canSendResetAgain
import dev.sebastiano.headroom.model.isSameExpiryAs
import java.util.UUID
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/**
 * Lets a device use one reset of a pool, with the numbers that it shows now.
 *
 * @property usedAt when a reset was used that the provider still shows. The number of resets is
 *   then not certain. Null when all is well.
 */
internal data class PoolTicket(val id: String, val usedAt: Instant?)

/** What a device sees of the resets of one account, next to their number. */
internal data class AccountResets(
    val tickets: Map<String, PoolTicket> = emptyMap(),
    val attempts: List<ResetAttemptEntity> = emptyList(),
)

/**
 * The tickets of all pools. A pool keeps its ticket until its resets change, or an attempt of the
 * account starts. They are only in memory, so a restart ends them all.
 */
internal class TicketBook {
    private class Issued(val pool: ResetPool, val ticket: PoolTicket)

    private val issued = mutableMapOf<Pair<String, String>, Issued>()

    @Synchronized
    fun ticket(accountId: String, pool: ResetPool, usedAt: Instant?): PoolTicket {
        val place = accountId to pool.id
        val old = issued[place]
        if (old != null && old.ticket.usedAt == usedAt && old.pool.hasSameResetsAs(pool)) {
            return old.ticket
        }
        val ticket = PoolTicket(UUID.randomUUID().toString(), usedAt)
        issued[place] = Issued(pool, ticket)
        return ticket
    }

    /** Whoever decides now must see first what this account's attempt did. */
    @Synchronized
    fun end(accountId: String) {
        issued.keys.removeAll { it.first == accountId }
    }
}

/** Some providers give the time left, so that the moment differs a little from sync to sync. */
private fun ResetPool.hasSameResetsAs(other: ResetPool): Boolean =
    available == other.available &&
        expiries.size == other.expiries.size &&
        expiries.sorted().zip(other.expiries.sorted()).all { (a, b) -> a.isSameExpiryAs(b) }

internal sealed interface ResetPermit {
    /** The hub would use no reset of this pool now. */
    data object No : ResetPermit

    /** @property usedAt see [PoolTicket.usedAt]. */
    data class Yes(val usedAt: Instant?) : ResetPermit
}

/** Whether a reset of [pool] can be used now. [attempts] are all those of this account. */
internal fun HubAccount.permitFor(
    pool: ResetPool,
    attempts: List<ResetAttemptEntity>,
    now: Instant,
): ResetPermit {
    val isReady = canUseResets && !state.isSignInExpired && pool.canUseNow
    if (!isReady || attempts.any { it.isOpen }) return ResetPermit.No
    val stillShown =
        attempts
            .filter { it.poolId == pool.id && it.state == LiveAttemptState.Used && !it.isGone }
            .filterNot { it.isGoneFrom(state.snapshot) }
            .maxOfOrNull { Instant.fromEpochMilliseconds(it.changedAt) }
    return when {
        stillShown == null -> ResetPermit.Yes(usedAt = null)
        now - stillShown < LONGEST_DELAY -> ResetPermit.No
        else -> ResetPermit.Yes(stillShown)
    }
}

/**
 * Whether the provider's list, read after this attempt used its reset, has it no more. A list from
 * before says nothing, and neither do the old resets that a failed read leaves.
 */
internal fun ResetAttemptEntity.isGoneFrom(snapshot: QuotaSnapshot?): Boolean {
    val expiry = expiry
    val isNewer = snapshot != null && snapshot.fetchedAt.toEpochMilliseconds() > changedAt
    if (!isNewer || snapshot.resetsReadFailed) return false
    if (expiry != null && expiry <= snapshot.fetchedAt) return true
    val pool = snapshot.resets?.pools?.find { it.id == poolId } ?: return true
    val hasFewer = availableBefore?.let { pool.available < it }
    val hasOthers = expiry?.let { gone -> pool.expiries.none { it.isSameExpiryAs(gone) } }
    // When there is nothing to compare, the new list is all that anybody can wait for.
    return if (hasFewer == null && hasOthers == null) true
    else hasFewer == true || hasOthers == true
}

/** Whether this is the reset that somebody saw who looked at [pool], and no later one. */
internal fun ResetTarget.isNextOf(pool: ResetPool): Boolean {
    val seen = pool.soonestExpiry
    val chosen = expiresAt
    val isSame = if (seen == null || chosen == null) seen == chosen else chosen.isSameExpiryAs(seen)
    return isSame && availableBefore?.let { it >= pool.available } != false
}

/** Two accounts that may be one subscription could use two resets for one decision. */
internal val HubAccount.canUseResets: Boolean
    get() = state.account.provider.canRedeemResets() && !isUnsure

/** What a device can do with this attempt when it is not clear. */
internal val ResetAttemptEntity.actions: Set<String>
    get() {
        if (state != LiveAttemptState.Unconfirmed) return emptySet()
        val provider = Provider.fromId(provider)
        return buildSet {
            // An old app did not save which reset it was.
            if (targetId != null && provider?.canCheckReset() == true) add(LiveAttemptAction.CHECK)
            if (targetId != null && provider?.canSendResetAgain() == true)
                add(LiveAttemptAction.RETRY)
            add(LiveAttemptAction.CLOSE)
        }
    }

/** After this time the user decides, as the provider may never take the used reset off its list. */
private val LONGEST_DELAY: Duration = 10.minutes
