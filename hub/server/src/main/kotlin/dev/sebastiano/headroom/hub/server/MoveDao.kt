package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.ForeignKey
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Update
import androidx.room3.Upsert
import dev.sebastiano.headroom.data.db.AccountEntity
import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.data.db.UsagePointEntity
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import dev.sebastiano.headroom.hub.protocol.MoveState

/**
 * One move of accounts from a device. The row stays for good, so that a late or repeated request
 * always gets the same answer. The accounts themselves are a secret of the type [SecretType.Move],
 * and are only there while the move is prepared.
 *
 * @property startedAt in milliseconds since 1970.
 * @property content the fingerprint of all that the device sent. Null when it sent nothing before
 *   it ended the move.
 * @property receipts a list of [MoveReceipt], as JSON.
 */
@Entity(tableName = "moves")
internal data class MoveEntity(
    @PrimaryKey val id: String,
    val deviceId: String,
    val startedAt: Long,
    val state: MoveState,
    val content: String?,
    val receipts: String,
)

/** Says that a sync of the app on [deviceName] found this event, and not the hub. */
@Entity(
    tableName = "moved_events",
    foreignKeys =
        [
            ForeignKey(
                entity = ResetEventEntity::class,
                parentColumns = ["id"],
                childColumns = ["eventId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
)
internal class MovedEventEntity(@PrimaryKey val eventId: Long, val deviceName: String)

/** An account whose resets the user must look at, before the hub uses them by itself. */
@Entity(
    tableName = "unchecked_accounts",
    foreignKeys =
        [
            ForeignKey(
                entity = AccountEntity::class,
                parentColumns = ["id"],
                childColumns = ["accountId"],
                onDelete = ForeignKey.CASCADE,
            ),
        ],
)
internal class UncheckedAccountEntity(@PrimaryKey val accountId: String)

@Dao
internal interface MoveDao {
    @Query("SELECT * FROM moves WHERE id = :id") suspend fun byId(id: String): MoveEntity?

    @Upsert suspend fun save(move: MoveEntity)

    /** Ends the moves that are too old, and those whose device is gone. */
    @Query(
        "UPDATE moves SET state = 'Aborted', receipts = '[]' WHERE state = 'Prepared' AND " +
            "(startedAt <= :before OR " +
            "deviceId NOT IN (SELECT id FROM devices WHERE number IS NULL))",
    )
    suspend fun abortOld(before: Long)

    /** No sign-in of a move stays after its end. */
    @Query(
        "DELETE FROM secrets WHERE type = :type " +
            "AND id NOT IN (SELECT id FROM moves WHERE state = 'Prepared')",
    )
    suspend fun deleteContents(type: String)

    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun addPoints(points: List<UsagePointEntity>)

    @Query("SELECT * FROM reset_events WHERE accountId = :accountId ORDER BY atEpochMs, id")
    suspend fun events(accountId: String): List<ResetEventEntity>

    @Update suspend fun replace(event: ResetEventEntity)

    @Insert suspend fun markMoved(event: MovedEventEntity)

    @Upsert suspend fun setUnchecked(account: UncheckedAccountEntity)

    @Query("DELETE FROM unchecked_accounts WHERE accountId = :accountId")
    suspend fun setChecked(accountId: String)
}
