package dev.sebastiano.headroom.data.db

import androidx.room3.Dao
import androidx.room3.Insert
import androidx.room3.OnConflictStrategy
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import dev.sebastiano.headroom.model.HistoryRetention
import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow

@Dao
public interface QuotaDao : UsageHistoryQueries, ResetEventQueries {
    @Transaction
    @Query("SELECT * FROM accounts ORDER BY position, rowid")
    public fun observeAccounts(): Flow<List<AccountWithWindows>>

    @Query("SELECT * FROM accounts ORDER BY position, rowid")
    public suspend fun accounts(): List<AccountEntity>

    @Query("SELECT * FROM accounts WHERE id = :id")
    public suspend fun account(id: String): AccountEntity?

    @Upsert public suspend fun upsertAccount(account: AccountEntity)

    @Query("DELETE FROM accounts WHERE id = :id") public suspend fun deleteAccount(id: String)

    @Query("UPDATE accounts SET nickname = :nickname WHERE id = :id")
    public suspend fun setNickname(id: String, nickname: String?)

    @Query("UPDATE accounts SET label = :label WHERE id = :id")
    public suspend fun setLabel(id: String, label: String)

    @Query("DELETE FROM windows WHERE accountId = :accountId")
    public suspend fun deleteWindows(accountId: String)

    @Upsert public suspend fun upsertWindows(windows: List<WindowEntity>)

    @Transaction
    @Query("SELECT * FROM accounts ORDER BY position, rowid")
    public suspend fun accountsWithWindows(): List<AccountWithWindows>

    @Query("UPDATE accounts SET lastError = :error WHERE id = :id")
    public suspend fun updateError(id: String, error: String)

    /**
     * Stores a fetch result, unless the account was removed while the fetch was running. In the
     * same transaction, [resetEvents] compares the account as stored before with this result, and
     * the redeems that no sync has settled yet, and says which resets were used or expired. When
     * [compactAtEpochMs] is set, points of [account] older than
     * [HistoryRetention.FULL_RESOLUTION_SPAN] are thinned into [HistoryRetention.LongTerm] buckets.
     */
    @Transaction
    public suspend fun storeSnapshot(
        account: AccountEntity,
        windows: List<WindowEntity>,
        points: List<UsagePointEntity>,
        pruneBeforeEpochMs: Long,
        resetEvents: ResetEventFinder = ResetEventFinder.None,
        compactAtEpochMs: Long? = null,
    ) {
        val previous = accountWithWindows(account.id) ?: return
        val found = resetEvents.find(previous, pendingRedeems(account.id))
        upsertAccount(account)
        deleteWindows(account.id)
        upsertWindows(windows)
        upsertPoints(points)
        pruneHistory(pruneBeforeEpochMs)
        if (compactAtEpochMs != null) {
            compactAccountHistory(account.id, Instant.fromEpochMilliseconds(compactAtEpochMs))
        }
        if (found.settledIds.isNotEmpty()) settleRedeems(found.settledIds)
        if (found.events.isNotEmpty()) insertResetEvents(found.events)
        pruneResetEvents(resetEvents.pruneBeforeEpochMs)
    }
}

/**
 * The usage history's queries and compaction. [QuotaDao] extends them, so a sync stores and
 * compacts points in one transaction.
 */
public interface UsageHistoryQueries {
    @Upsert public suspend fun upsertPoints(points: List<UsagePointEntity>)

    @Query(
        "SELECT * FROM usage_points WHERE accountId = :accountId AND windowId = :windowId " +
            "ORDER BY atEpochMs",
    )
    public fun observeHistory(accountId: String, windowId: String): Flow<List<UsagePointEntity>>

    @Query("DELETE FROM usage_points WHERE atEpochMs < :beforeEpochMs")
    public suspend fun pruneHistory(beforeEpochMs: Long)

    @Query(
        "SELECT * FROM usage_points WHERE accountId = :accountId " +
            "AND atEpochMs < :beforeEpochMs ORDER BY windowId, atEpochMs",
    )
    public suspend fun pointsBefore(accountId: String, beforeEpochMs: Long): List<UsagePointEntity>

    @Query(
        "DELETE FROM usage_points WHERE accountId = :accountId AND windowId = :windowId " +
            "AND atEpochMs IN (:atEpochMs)",
    )
    public suspend fun deletePoints(accountId: String, windowId: String, atEpochMs: List<Long>)

    public suspend fun compactAccountHistory(accountId: String, now: Instant) {
        val beforeEpochMs = now.minus(HistoryRetention.FULL_RESOLUTION_SPAN).toEpochMilliseconds()
        pointsBefore(accountId, beforeEpochMs)
            .groupBy { it.windowId }
            .forEach { (windowId, windowPoints) ->
                val toDelete =
                    HistoryRetention.LongTerm.toDelete(
                            windowPoints.map { it.toDomain() },
                            now,
                        )
                        .map { it.at.toEpochMilliseconds() }
                toDelete.chunked(DELETE_CHUNK_SIZE).forEach { chunk ->
                    deletePoints(accountId, windowId, chunk)
                }
            }
    }
}

private const val DELETE_CHUNK_SIZE = 500

/** What a sync stores in the reset history: see [QuotaDao.storeSnapshot]. */
public interface ResetEventFinder {
    /** Events older than this are deleted. */
    public val pruneBeforeEpochMs: Long

    public fun find(previous: AccountWithWindows, pending: List<ResetEventEntity>): FoundResetEvents

    public object None : ResetEventFinder {
        override val pruneBeforeEpochMs: Long = Long.MIN_VALUE

        override fun find(
            previous: AccountWithWindows,
            pending: List<ResetEventEntity>,
        ): FoundResetEvents = FoundResetEvents(emptyList(), emptyList())
    }
}

public data class FoundResetEvents(val events: List<ResetEventEntity>, val settledIds: List<Long>)

/**
 * The reset history's queries. [QuotaDao] extends them, so a sync stores both in one transaction.
 */
public interface ResetEventQueries {
    @Transaction
    @Query("SELECT * FROM accounts WHERE id = :id")
    public suspend fun accountWithWindows(id: String): AccountWithWindows?

    /** Inserts a reset event. A redeem whose attempt key is already stored is left out. */
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    public suspend fun insertResetEvent(event: ResetEventEntity): Long

    @Insert public suspend fun insertResetEvents(events: List<ResetEventEntity>)

    /**
     * The redeems that no sync has matched yet. They stay pending until one does, however long that
     * takes, so a reset is never counted twice; the yearly pruning removes them in the end.
     */
    @Query(
        "SELECT * FROM reset_events WHERE accountId = :accountId AND settled = 0 " +
            "ORDER BY atEpochMs, id",
    )
    public suspend fun pendingRedeems(accountId: String): List<ResetEventEntity>

    @Query("UPDATE reset_events SET settled = 1 WHERE id IN (:ids)")
    public suspend fun settleRedeems(ids: List<Long>)

    @Query("SELECT * FROM reset_events WHERE atEpochMs >= :sinceEpochMs ORDER BY atEpochMs, id")
    public fun observeResetEvents(sinceEpochMs: Long): Flow<List<ResetEventEntity>>

    @Query("DELETE FROM reset_events WHERE atEpochMs < :beforeEpochMs")
    public suspend fun pruneResetEvents(beforeEpochMs: Long)

    @Query("SELECT COUNT(*) FROM reset_events WHERE attemptKey = :attemptKey")
    public suspend fun attemptCount(attemptKey: String): Int

    @Query(
        "SELECT * FROM reset_events WHERE accountId = :accountId AND poolId = :poolId " +
            "AND attemptKey IS NULL AND (" +
            "(kind = 'Used' AND source = 'Elsewhere' AND atEpochMs >= :sinceEpochMs " +
            "AND (expiresAtEpochMs IS NULL OR expiresAtEpochMs > :attemptedAtEpochMs)) " +
            "OR (kind = 'Expired' AND atEpochMs >= :attemptedAtEpochMs " +
            "AND expiresAtEpochMs > :attemptedAtEpochMs)" +
            ") ORDER BY CASE WHEN expiresAtEpochMs IS NULL THEN 1 ELSE 0 END ASC, " +
            "expiresAtEpochMs ASC, atEpochMs DESC, id DESC LIMIT 1",
    )
    public suspend fun claimableResetEvent(
        accountId: String,
        poolId: String,
        sinceEpochMs: Long,
        attemptedAtEpochMs: Long,
    ): ResetEventEntity?

    @Query(
        "UPDATE reset_events SET kind = 'Used', source = 'Headroom', atEpochMs = :atEpochMs, " +
            "attemptKey = :attemptKey WHERE id = :id",
    )
    public suspend fun claimResetEvent(id: Long, atEpochMs: Long, attemptKey: String)

    /**
     * Records a redeem that worked in Headroom, in one transaction with respect to the syncs. A
     * second call with the same attempt key records nothing. When a sync stored after the provider
     * used the reset but before this call, it recorded that reset as used elsewhere since
     * [claimSinceEpochMs], or as expired when the confirmation came after its expiry: the redeem
     * takes over the earliest such reset instead of counting it twice.
     */
    @Transaction
    public suspend fun recordRedeem(
        accountId: String,
        claimSinceEpochMs: Long,
        event: (AccountWithWindows) -> ResetEventEntity,
    ) {
        val stored = accountWithWindows(accountId) ?: return
        val redeem = event(stored)
        val key = redeem.attemptKey ?: return
        if (attemptCount(key) > 0) return
        val claimed =
            claimableResetEvent(accountId, redeem.poolId, claimSinceEpochMs, redeem.atEpochMs)
        if (claimed != null) {
            claimResetEvent(claimed.id, redeem.atEpochMs, key)
        } else {
            insertResetEvent(redeem)
        }
    }
}
