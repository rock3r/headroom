package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.model.ResetEventKind
import dev.sebastiano.headroom.model.ResetUseSource
import dev.sebastiano.headroom.model.isSameExpiryAs
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant

/** What to write so that the hub's reset history has the app's too. */
internal class MergedEvents(
    val added: List<ResetEventEntity>,
    /** Each has the ID of the hub's event that it replaces. */
    val replaced: List<ResetEventEntity>,
)

/**
 * Brings the [moved] reset history together with the [own] one of the same account. A use with a
 * key is certain. A sync on the other side may have found the same use without its key, and then
 * they are one event, if there is only one that it can be. In doubt both stay: the history may show
 * a reset twice, but it loses none.
 *
 * @param hasResets whether the hub has read this account's resets before.
 */
internal fun mergeResetEvents(
    own: List<ResetEventEntity>,
    moved: List<ResetEventEntity>,
    hasResets: Boolean,
): MergedEvents {
    val keys = own.mapNotNull { it.attemptKey }.toSet()
    val left = own.toMutableList()
    val added = mutableListOf<ResetEventEntity>()
    val replaced = mutableListOf<ResetEventEntity>()
    moved.forEach { event ->
        val same = left.filter { event.isUseFoundBy(it) || it.isUseFoundBy(event) }
        val only = same.singleOrNull()
        when {
            event.attemptKey in keys && event.attemptKey != null -> Unit
            only != null -> {
                left -= only
                if (event.attemptKey != null) replaced += event.copy(id = only.id, settled = true)
            }
            // A use that waits for its sync would swallow a later one, if the hub cannot see it go.
            else -> added += event.copy(settled = event.settled || !hasResets || same.isNotEmpty())
        }
    }
    return MergedEvents(added, replaced)
}

/** Whether [other] can be this use, as a sync saw it that did not know who had used the reset. */
private fun ResetEventEntity.isUseFoundBy(other: ResetEventEntity): Boolean {
    val isFound =
        other.kind == ResetEventKind.Expired.name || other.source == ResetUseSource.Elsewhere.name
    if (attemptKey == null || other.attemptKey != null || !isFound) return false
    val later = other.at - at
    return poolId == other.poolId && later >= -CLOCK_DIFFERENCE && hasExpiryOf(other)
}

private fun ResetEventEntity.hasExpiryOf(other: ResetEventEntity): Boolean {
    val mine = expiresAtEpochMs?.let(Instant::fromEpochMilliseconds)
    val others = other.expiresAtEpochMs?.let(Instant::fromEpochMilliseconds)
    // Without an expiry only the time can tell, and a sync does not take longer than this.
    return if (mine == null || others == null) mine == others && other.at - at <= LONGEST_SYNC_WAIT
    else mine.isSameExpiryAs(others)
}

private val ResetEventEntity.at: Instant
    get() = Instant.fromEpochMilliseconds(atEpochMs)

private val CLOCK_DIFFERENCE = 5.minutes
private val LONGEST_SYNC_WAIT = 1.days
