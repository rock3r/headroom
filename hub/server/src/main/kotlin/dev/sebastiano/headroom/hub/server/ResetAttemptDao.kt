package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAnswer
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.model.ResetTarget
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

/**
 * One attempt to use a reset. It is here before the request goes out, and stays for good, so that
 * an old request can never count as a new one. It holds no secret.
 *
 * It has no link to the accounts table: a request may still run when its account goes.
 *
 * @property provider its ID.
 * @property ticket the one that the request had: with [accountId] and [poolId], its content.
 * @property at when it was sent first, in milliseconds since 1970, as the other times.
 * @property targetId the reset that it uses. Null when nothing was sent.
 * @property availableBefore see [ResetTarget.availableBefore].
 * @property changedAt when [state] became what it is.
 * @property wasOverBefore whether an app has brought this attempt when it was over. That app has
 *   told the user what it did.
 * @property isGone whether the provider has stopped showing the used reset.
 */
@Entity(tableName = "reset_attempts")
internal data class ResetAttemptEntity(
    @PrimaryKey val attemptKey: String,
    val accountId: String,
    val provider: String,
    val poolId: String,
    val poolLabel: String,
    val ticket: String,
    val at: Long,
    val changedAt: Long,
    val state: LiveAttemptState,
    val targetId: String? = null,
    val expiresAt: Long? = null,
    val availableBefore: Int? = null,
    val answer: LiveAttemptAnswer? = null,
    val resetsLeft: Int? = null,
    val retryAt: Long? = null,
    val isGone: Boolean = false,
    val isAutomatic: Boolean = false,
    val wasOverBefore: Boolean = false,
) {
    /** The account takes no other attempt before this one is clear. */
    val isOpen: Boolean
        get() = state == LiveAttemptState.Sending || state == LiveAttemptState.Unconfirmed

    val expiry: Instant?
        get() = expiresAt?.let(Instant::fromEpochMilliseconds)

    val target: ResetTarget?
        get() = targetId?.let { ResetTarget(it, expiry, availableBefore) }
}

@Dao
internal interface ResetAttemptDao {
    @Query("SELECT * FROM reset_attempts WHERE attemptKey = :key")
    suspend fun byKey(key: String): ResetAttemptEntity?

    @Query("SELECT * FROM reset_attempts WHERE accountId = :accountId ORDER BY at, rowid")
    suspend fun ofAccount(accountId: String): List<ResetAttemptEntity>

    @Query("SELECT * FROM reset_attempts ORDER BY at, rowid")
    fun observe(): Flow<List<ResetAttemptEntity>>

    @Upsert suspend fun save(attempt: ResetAttemptEntity)

    /** Saves the attempt and what [also] writes, or nothing. */
    @Transaction
    suspend fun saveWith(attempt: ResetAttemptEntity, also: suspend () -> Unit) {
        save(attempt)
        also()
    }

    /** Nobody waits for these answers any more, so nobody knows what the requests did. */
    @Query("UPDATE reset_attempts SET state = 'Unconfirmed' WHERE state = 'Sending'")
    suspend fun interrupted()

    @Query(
        "UPDATE reset_attempts SET state = 'Unconfirmed' " +
            "WHERE state = 'Sending' AND attemptKey = :key",
    )
    suspend fun interrupted(key: String)

    @Query("UPDATE reset_attempts SET isGone = 1 WHERE attemptKey = :key")
    suspend fun setGone(key: String)

    /** Not when somebody has just started to send it again. */
    @Query(
        "UPDATE reset_attempts SET state = 'Closed', answer = 'Expired', changedAt = :now " +
            "WHERE state = 'Unconfirmed' AND attemptKey = :key",
    )
    suspend fun setExpired(key: String, now: Long)
}
