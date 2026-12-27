package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query

/**
 * An app that has used a pairing code.
 *
 * @property tokenHash the SHA-256 of its token, because the hub never needs the token itself.
 * @property number what the dashboard shows until the device is approved. Null after that.
 * @property addedAt in milliseconds since 1970.
 */
@Entity(tableName = "devices", indices = [Index("tokenHash", unique = true)])
internal class DeviceEntity(
    @PrimaryKey val id: String,
    val name: String,
    val tokenHash: String,
    val number: String?,
    val addedAt: Long,
)

@Dao
internal interface DeviceDao {
    /** Those that wait for the user come first. */
    @Query("SELECT * FROM devices ORDER BY number IS NULL, addedAt, id")
    suspend fun all(): List<DeviceEntity>

    @Query("SELECT * FROM devices WHERE id = :id") suspend fun byId(id: String): DeviceEntity?

    @Query("SELECT * FROM devices WHERE tokenHash = :hash")
    suspend fun byTokenHash(hash: String): DeviceEntity?

    @Insert suspend fun insert(device: DeviceEntity)

    @Query("UPDATE devices SET number = NULL WHERE id = :id") suspend fun approve(id: String)

    @Query("DELETE FROM devices WHERE id = :id") suspend fun delete(id: String)

    @Query("DELETE FROM devices WHERE number IS NOT NULL AND addedAt <= :time")
    suspend fun deleteWaitingSince(time: Long)
}
