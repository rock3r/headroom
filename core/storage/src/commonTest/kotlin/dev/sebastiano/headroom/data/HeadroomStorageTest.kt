package dev.sebastiano.headroom.data

import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import dev.sebastiano.headroom.data.db.AccountEntity
import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.data.db.TestDirectory
import dev.sebastiano.headroom.data.db.UsagePointEntity
import dev.sebastiano.headroom.data.db.inMemoryDatabase
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class HeadroomStorageTest {
    @Test
    fun `the history of an account is all of it and nothing else`() = runTest {
        val folder = TestDirectory()
        val database = inMemoryDatabase()
        fun preferences(name: String) =
            PreferenceDataStoreFactory.createWithPath(scope = backgroundScope) {
                folder.path / "$name.preferences_pb"
            }
        val storage = HeadroomStorage(database, preferences("settings"), preferences("alerts"))
        val dao = database.quotaDao()
        listOf("a", "b").forEach {
            dao.upsertAccount(AccountEntity(it, "codex", it, null, null, null))
            dao.upsertPoints(listOf(point(it, "weekly", 1), point(it, "session", 2)))
            dao.insertResetEvent(event(it))
        }

        val history = storage.historyOf("a")

        assertEquals(
            setOf(point("a", "weekly", 1), point("a", "session", 2)),
            history.points.toSet(),
        )
        assertEquals(listOf("a"), history.events.map { it.accountId })
        database.close()
        folder.close()
    }

    private fun point(accountId: String, windowId: String, at: Long) =
        UsagePointEntity(accountId, windowId, at, usedPercent = 10.0)

    private fun event(accountId: String) =
        ResetEventEntity(
            accountId = accountId,
            provider = "codex",
            poolId = "pool",
            poolLabel = "Resets",
            kind = "Used",
            atEpochMs = 1,
            expiresAtEpochMs = null,
            source = "Headroom",
            givenBackSession = null,
            givenBackDaily = null,
            givenBackWeekly = null,
            givenBackMonthly = null,
            givenBackEstimated = false,
            attemptKey = "key of $accountId",
            settled = false,
        )
}
