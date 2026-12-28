package dev.sebastiano.headroom.model

import kotlin.time.Clock
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.atomicfu.locks.SynchronizedObject
import kotlinx.atomicfu.locks.synchronized

/**
 * The one reset that an attempt uses. It is chosen and saved before anything is sent, so a second
 * try of the attempt can never use another reset. It holds no secret.
 */
public data class ResetTarget(
    /**
     * What the provider calls it: Codex's credit, Grok's token, Claude's grant. Z.AI only knows
     * kinds of resets, so there it is the pool.
     */
    val id: String,
    /** When this reset expires, when the provider says. */
    val expiresAt: Instant?,
    /** How many resets the pool had before the send, this one included, when that is known. */
    val availableBefore: Int? = null,
) {
    /** How many resets the pool has once this one is used. */
    val leftAfterUse: Int?
        get() = availableBefore?.minus(1)?.coerceAtLeast(0)
}

public enum class ResetAttemptState {
    /** It was sent, or was about to be, and no clear answer came: the reset may be used. */
    Open,
    /** It used its reset. */
    Used,
    /** The user gave up on it without knowing what it did. It counts as used. */
    Closed,
}

/** One attempt to use a reset, as [ResetAttemptStore] keeps it. It holds no secret. */
public data class ResetAttempt(
    val accountId: String,
    val poolId: String,
    val key: String,
    /** When it was sent first. */
    val at: Instant,
    /** Null only for an attempt that an older version of Headroom saved. */
    val target: ResetTarget?,
    val state: ResetAttemptState = ResetAttemptState.Open,
    /** Headroom started it by itself, right before the reset expired. */
    val isAutomatic: Boolean = false,
)

/** The pool of [attempt]. It can be gone, as the attempt may have used the last reset in it. */
public fun ResetAvailability?.poolOf(attempt: ResetAttempt): ResetPool =
    this?.pools?.firstOrNull { it.id == attempt.poolId }
        ?: ResetPool(attempt.poolId, attempt.poolId, available = 0, ResetScope.Unknown)

/** Keeps the attempts across process restarts. Reads and writes must be quick. */
public interface ResetAttemptStore {
    public fun load(): List<ResetAttempt>

    /** Returns only once the attempts are on disk. False when they could not be saved. */
    public fun save(attempts: List<ResetAttempt>): Boolean

    public companion object {
        /** Keeps nothing: the attempts live only as long as the process. */
        public val None: ResetAttemptStore =
            object : ResetAttemptStore {
                override fun load(): List<ResetAttempt> = emptyList()

                override fun save(attempts: List<ResetAttempt>): Boolean = true
            }
    }
}

/**
 * The attempts to use a reset. Each one is saved as [ResetAttemptState.Open] before it is sent. So
 * whatever happens next, a lost answer, a crash or a restart, Headroom knows that this very reset
 * may be gone, and uses no other one by mistake.
 *
 * An open attempt is kept until its reset expires: nothing can use the reset after that. A used or
 * closed one is kept for as long, so that Headroom does not use the same opportunity again by
 * itself.
 */
public class ResetAttempts(
    private val clock: () -> Instant = Clock.System::now,
    private val store: ResetAttemptStore = ResetAttemptStore.None,
) {
    private val lock = SynchronizedObject()
    private var saved: List<ResetAttempt>? = null

    /** The attempt of the account that is not settled yet. There is at most one. */
    public fun open(accountId: String): ResetAttempt? =
        synchronized(lock) {
            current().firstOrNull {
                it.accountId == accountId && it.state == ResetAttemptState.Open
            }
        }

    /** Every attempt of the account that still counts, settled or not. */
    public fun of(accountId: String): List<ResetAttempt> =
        synchronized(lock) { current().filter { it.accountId == accountId } }

    /** Saves an attempt that is about to be sent. When this is false, it must not be sent. */
    public fun start(attempt: ResetAttempt): Boolean =
        synchronized(lock) {
            val updated = current() + attempt
            store.save(updated).also { if (it) saved = updated }
        }

    /** The attempt used its reset. */
    public fun markUsed(key: String): Unit = finish(key, ResetAttemptState.Used)

    /** The user gave up on the attempt. */
    public fun close(key: String): Unit = finish(key, ResetAttemptState.Closed)

    /** The provider clearly said that the attempt used nothing. */
    public fun remove(key: String): Unit = update { all -> all.filterNot { it.key == key } }

    /**
     * True when [next], which a fresh list still shows, was used or may have been. Of the resets
     * that expire together, Headroom uses only one by itself. One that the user used does not count
     * once the list shows that it is gone.
     */
    public fun isSpent(accountId: String, poolId: String, next: ResetTarget): Boolean =
        synchronized(lock) {
            current().any {
                it.accountId == accountId &&
                    it.poolId == poolId &&
                    it.isForSameExpiryAs(next) &&
                    (it.isAutomatic || !it.isGoneFromListOf(next))
            }
        }

    private fun ResetAttempt.isForSameExpiryAs(next: ResetTarget): Boolean {
        val expiresAt = next.expiresAt ?: return false
        return target?.expiresAt?.isSameExpiryAs(expiresAt) == true
    }

    private fun ResetAttempt.isGoneFromListOf(next: ResetTarget): Boolean {
        val before = target?.availableBefore
        val isFewer = before != null && next.availableBefore?.let { it < before } == true
        return when (state) {
            ResetAttemptState.Open -> false
            ResetAttemptState.Used -> isFewer || next.id != target?.id
            ResetAttemptState.Closed -> isFewer
        }
    }

    private fun finish(key: String, state: ResetAttemptState): Unit = update { all ->
        all.map { if (it.key == key) it.copy(state = state) else it }
    }

    /** A change that cannot be saved still counts until the app stops. */
    private fun update(change: (List<ResetAttempt>) -> List<ResetAttempt>) {
        synchronized(lock) {
            val updated = change(current()).filterNot(::isOver)
            saved = updated
            store.save(updated)
        }
    }

    private fun current(): List<ResetAttempt> =
        (saved ?: store.load()).filterNot(::isOver).also { saved = it }

    private fun isOver(attempt: ResetAttempt): Boolean {
        val target = attempt.target ?: return attempt.at + OLD_LIFETIME <= clock()
        val expiresAt = target.expiresAt ?: return attempt.state != ResetAttemptState.Open
        return expiresAt <= clock()
    }

    private companion object {
        /** For how long the versions that saved no target remembered an attempt. */
        val OLD_LIFETIME = 10.minutes
    }
}
