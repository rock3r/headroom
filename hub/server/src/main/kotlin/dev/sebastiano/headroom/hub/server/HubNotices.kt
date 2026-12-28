package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.LiveGivenBack
import dev.sebastiano.headroom.hub.protocol.LiveNotice
import dev.sebastiano.headroom.hub.protocol.LiveNoticeKind
import dev.sebastiano.headroom.hub.protocol.LiveNoticeReason
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import kotlin.time.Clock
import kotlin.time.Duration.Companion.days
import kotlinx.coroutines.flow.Flow

/**
 * One message for the user.
 *
 * @property number SQLite never gives the same one twice, also after a delete.
 * @property poolId with [accountId] and [expiresAt], the reset that this is about.
 * @property givenBack as JSON.
 */
@Entity(tableName = "notices")
internal data class NoticeEntity(
    @PrimaryKey(autoGenerate = true) val number: Long = 0,
    val at: Long,
    val kind: LiveNoticeKind,
    val accountId: String,
    val provider: String,
    val accountName: String,
    val poolId: String,
    val poolLabel: String,
    val expiresAt: Long,
    val reason: LiveNoticeReason? = null,
    val isTriedAgain: Boolean = false,
    val givenBack: String = "[]",
)

@Dao
internal interface NoticeDao {
    @Insert suspend fun add(notice: NoticeEntity)

    @Query("SELECT * FROM notices ORDER BY number") suspend fun all(): List<NoticeEntity>

    @Query("SELECT COALESCE(MAX(number), 0) FROM notices") fun observeLast(): Flow<Long>

    /** The newest one stays, so that its number is still known. */
    @Query(
        "DELETE FROM notices WHERE at < :time AND number < (SELECT MAX(number) FROM notices)",
    )
    suspend fun deleteBefore(time: Long)
}

/** The messages for all devices. Each device remembers which one it showed last. */
internal class HubNotices(private val dao: NoticeDao, private val clock: Clock) {
    val last: Flow<Long> = dao.observeLast()

    suspend fun all(): List<NoticeEntity> = dao.all()

    suspend fun add(notice: NoticeEntity) {
        dao.add(notice)
        dao.deleteBefore((clock.now() - KEPT_FOR).toEpochMilliseconds())
    }

    suspend fun after(number: Long): LiveNotices {
        val kept = dao.all()
        val oldest = kept.firstOrNull()?.number ?: 1
        return LiveNotices(
            notices = kept.filter { it.number > number }.map { it.toMessage() },
            isIncomplete = number < oldest - 1,
        )
    }

    private fun NoticeEntity.toMessage() =
        LiveNotice(
            number = number,
            at = at,
            kind = kind,
            accountId = accountId,
            provider = provider,
            accountName = accountName,
            poolLabel = poolLabel,
            expiresAt = expiresAt,
            reason = reason,
            isTriedAgain = isTriedAgain,
            givenBack = HubJson.decodeFromString<List<LiveGivenBack>>(givenBack),
        )

    private companion object {
        val KEPT_FOR = 30.days
    }
}
