package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Query
import androidx.room3.Upsert
import dev.sebastiano.headroom.hub.protocol.LiveAskAnswer

/**
 * One time that somebody asked for another reset of an account. It is here before the request goes
 * out, and stays for good, so that an old request can never count as a new one.
 *
 * @property askKey the key from the device.
 * @property sentKey the key that the provider got. It is an older one when that request had no
 *   clear end.
 * @property answer null while the hub waits for the provider.
 * @property canSendAgain see [dev.sebastiano.headroom.quota.AskAnswer.canSendAgain].
 * @property nextAt nobody may ask before this time, in milliseconds since 1970.
 */
@Entity(tableName = "reset_asks", primaryKeys = ["accountId", "askKey"])
internal data class ResetAskEntity(
    val accountId: String,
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
    suspend fun of(accountId: String): List<ResetAskEntity>

    @Upsert suspend fun save(ask: ResetAskEntity)

    /** Saves the answer for each device that asked with this [sentKey]. */
    @Query(
        "UPDATE reset_asks SET answer = :answer, canSendAgain = :canSendAgain, nextAt = :nextAt " +
            "WHERE accountId = :accountId AND sentKey = :sentKey",
    )
    suspend fun answer(
        accountId: String,
        sentKey: String,
        answer: LiveAskAnswer,
        canSendAgain: Boolean,
        nextAt: Long?,
    )
}
