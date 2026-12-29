package dev.sebastiano.headroom.hub.server

import androidx.room3.ColumnInfo
import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import kotlinx.coroutines.flow.Flow

/**
 * An app that has used a pairing code.
 *
 * @property tokenHash the SHA-256 of its token, because the hub never needs the token itself.
 * @property number what the dashboard shows until the user has typed it into the app. Null after
 *   that.
 * @property wrongNumbers how many wrong ones the app has sent.
 * @property addedAt in milliseconds since 1970.
 * @property seenAt when the device last asked for something, in milliseconds since 1970.
 * @property readOnly whether the hub refuses all changes from it.
 */
@Entity(tableName = "devices", indices = [Index("tokenHash", unique = true)])
internal class DeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tokenHash: String,
    val number: String?,
    val addedAt: Long,
    val seenAt: Long,
    val wrongNumbers: Int = 0,
    @ColumnInfo(defaultValue = "0") val readOnly: Boolean = false,
)

@Dao
internal interface DeviceDao {
    /** Those that wait for the user come first. */
    @Query("SELECT * FROM devices ORDER BY number IS NULL, addedAt, id")
    suspend fun all(): List<DeviceEntity>

    @Query("SELECT * FROM devices WHERE id = :id") suspend fun byId(id: String): DeviceEntity?

    @Query("SELECT * FROM devices WHERE tokenHash = :hash")
    suspend fun byTokenHash(hash: String): DeviceEntity?

    /**
     * Whether the device is read-only. Null when there is no such device, or when it still waits
     * for the user.
     */
    @Query("SELECT readOnly FROM devices WHERE id = :id AND number IS NULL")
    fun observeReadOnly(id: String): Flow<Boolean?>

    @Insert suspend fun insert(device: DeviceEntity)

    @Query("UPDATE devices SET number = NULL WHERE id = :id") suspend fun pair(id: String)

    @Query("UPDATE devices SET wrongNumbers = wrongNumbers + 1 WHERE id = :id")
    suspend fun countWrongNumber(id: String)

    @Query("UPDATE devices SET readOnly = :readOnly WHERE id = :id")
    suspend fun setReadOnly(id: String, readOnly: Boolean)

    @Query("UPDATE devices SET seenAt = :time WHERE id = :id")
    suspend fun markSeen(id: String, time: Long)

    @Query("DELETE FROM devices WHERE id = :id") suspend fun delete(id: String)

    @Query("DELETE FROM devices WHERE number IS NOT NULL AND addedAt <= :time")
    suspend fun deleteWaitingSince(time: Long)
}
