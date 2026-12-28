package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Upsert
import dev.sebastiano.headroom.hub.protocol.LiveAskAnswer

/**
 * The last time that somebody asked for another reset of an account. It is here before the request
 * goes out.
 *
 * @property askKey the key from the device.
 * @property sentKey the key that the provider got. It is an older one when that request had no
 *   clear end.
 * @property answer null while the hub waits for the provider.
 * @property canSendAgain see [dev.sebastiano.headroom.quota.AskAnswer.canSendAgain].
 * @property nextAt nobody may ask before this time, in milliseconds since 1970.
 */
@Entity(tableName = "reset_asks")
internal data class ResetAskEntity(
    @PrimaryKey val accountId: String,
    val askKey: String,
    val sentKey: String,
    val answer: LiveAskAnswer? = null,
    val canSendAgain: Boolean = false,
    val nextAt: Long? = null,
) {
    /** The provider may have this request already, so the next one must be the same. */
    val isOpen: Boolean
        get() = answer == null || canSendAgain
}

@Dao
internal interface ResetAskDao {
    @Query("SELECT * FROM reset_asks WHERE accountId = :accountId")
    suspend fun of(accountId: String): ResetAskEntity?

    @Upsert suspend fun save(ask: ResetAskEntity)
}
