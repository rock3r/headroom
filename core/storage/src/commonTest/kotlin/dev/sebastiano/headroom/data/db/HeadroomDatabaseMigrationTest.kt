package dev.sebastiano.headroom.data.db

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetAttemptKey
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull
import kotlin.time.Instant
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest

class HeadroomDatabaseMigrationTest {
    private val directory = TestDirectory()
    private val file = directory.path / NAME

    @AfterTest
    fun tearDown() {
        directory.close()
    }

    /** Opens an old version of the database file directly, without Room. */
    private fun oldDatabase(): SQLiteConnection = BundledSQLiteDriver().open(file.toString())

    @Test
    fun `accounts saved before nicknames existed survive the upgrade`() = runTest {
        oldDatabase().use { v1 ->
            VERSION_1_SCHEMA.forEach { v1.execSQL(it) }
            v1.execSQL(
                "INSERT INTO accounts (id, provider, label) VALUES ('a1', 'claude', 'sam@example.com')",
            )
            v1.execSQL("PRAGMA user_version = 1")
        }

        val db = openCurrent()
        try {
            val account = db.quotaDao().accounts().single()
            assertEquals("a1", account.id)
            assertEquals("sam@example.com", account.label)
            assertNull(account.nickname)
        } finally {
            db.close()
        }
    }

    @Test
    fun `windows saved before credit amounts existed survive the upgrade`() = runTest {
        oldDatabase().use { v2 ->
            VERSION_1_SCHEMA.forEach { v2.execSQL(it) }
            v2.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
            v2.execSQL(
                "INSERT INTO accounts (id, provider, label, nickname) " +
                    "VALUES ('a1', 'jetbrains', 'sam@example.com', 'Work')",
            )
            v2.execSQL(
                "INSERT INTO windows (accountId, windowId, position, label, kind, usedPercent, " +
                    "isUnlimited) VALUES ('a1', 'ai_credits', 0, 'Monthly', 'Monthly', 25.0, 0)",
            )
            v2.execSQL("PRAGMA user_version = 2")
        }

        val db = openCurrent()
        try {
            val stored = db.quotaDao().accounts().single()
            assertEquals("Work", stored.nickname)
            val window = db.quotaDao().observeAccounts().first().single().windows.single()
            assertEquals("ai_credits", window.windowId)
            assertEquals(25.0, window.usedPercent)
            assertNull(window.usedAmount)
            assertNull(window.limitAmount)
            assertNull(window.amountUnit)
        } finally {
            db.close()
        }
    }

    @Test
    fun `accounts saved before they could be reordered keep the order they were added in`() =
        runTest {
            oldDatabase().use { v3 ->
                VERSION_1_SCHEMA.forEach { v3.execSQL(it) }
                v3.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
                v3.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
                v3.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
                v3.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
                // Not in id order, so the test tells rowid order from id order.
                listOf("zeta", "alpha", "mid").forEach { id ->
                    v3.execSQL(
                        "INSERT INTO accounts (id, provider, label) VALUES ('$id', 'claude', '$id')",
                    )
                }
                v3.execSQL("PRAGMA user_version = 3")
            }

            val db = openCurrent()
            try {
                val accounts = db.quotaDao().accounts()
                assertEquals(listOf("zeta", "alpha", "mid"), accounts.map { it.id })
                assertEquals(listOf(0, 1, 2), accounts.map { it.position })
            } finally {
                db.close()
            }
        }

    @Test
    fun `windows saved before credits and unknown windows existed are recognised with no expiry`() =
        runTest {
            oldDatabase().use { v4 ->
                VERSION_1_SCHEMA.forEach { v4.execSQL(it) }
                v4.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
                v4.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
                v4.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
                v4.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
                v4.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
                v4.execSQL(
                    "INSERT INTO accounts (id, provider, label) VALUES ('a1', 'claude', 'a1')",
                )
                v4.execSQL(
                    "INSERT INTO windows (accountId, windowId, position, label, kind, " +
                        "usedPercent, isUnlimited) " +
                        "VALUES ('a1', 'seven_day', 0, 'Weekly', 'Weekly', 71.0, 0)",
                )
                v4.execSQL("PRAGMA user_version = 4")
            }

            val db = openCurrent()
            try {
                val window = db.quotaDao().observeAccounts().first().single().windows.single()
                assertEquals("seven_day", window.windowId)
                assertNull(window.expiresAtEpochMs)
                assertEquals(true, window.isRecognised)
            } finally {
                db.close()
            }
        }

    @Test
    fun `accounts saved before resets were stored have none`() = runTest {
        oldDatabase().use { v5 ->
            VERSION_1_SCHEMA.forEach { v5.execSQL(it) }
            v5.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
            v5.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
            v5.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
            v5.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
            v5.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            v5.execSQL("ALTER TABLE windows ADD COLUMN expiresAtEpochMs INTEGER")
            v5.execSQL("ALTER TABLE windows ADD COLUMN isRecognised INTEGER NOT NULL DEFAULT 1")
            v5.execSQL("INSERT INTO accounts (id, provider, label) VALUES ('a1', 'grok', 'a1')")
            v5.execSQL("PRAGMA user_version = 5")
        }

        val db = openCurrent()
        try {
            val account = db.quotaDao().observeAccounts().first().single().account
            assertEquals("a1", account.id)
            assertNull(account.resetsJson)
        } finally {
            db.close()
        }
    }

    @Test
    fun `accounts saved before the reset history existed start with an empty one`() = runTest {
        oldDatabase().use { v6 ->
            VERSION_1_SCHEMA.forEach { v6.execSQL(it) }
            v6.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
            v6.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
            v6.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
            v6.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
            v6.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            v6.execSQL("ALTER TABLE windows ADD COLUMN expiresAtEpochMs INTEGER")
            v6.execSQL("ALTER TABLE windows ADD COLUMN isRecognised INTEGER NOT NULL DEFAULT 1")
            v6.execSQL("ALTER TABLE accounts ADD COLUMN resetsJson TEXT")
            v6.execSQL("INSERT INTO accounts (id, provider, label) VALUES ('a1', 'codex', 'a1')")
            v6.execSQL("PRAGMA user_version = 6")
        }

        val db = openCurrent()
        try {
            val log = RoomResetEventLog(db.quotaDao(), clock = { Instant.fromEpochSeconds(0) })
            log.redeemed(Account("a1", Provider.Codex, "a1"), "credits", ResetAttemptKey("k"))
            assertEquals(1, log.events(Instant.fromEpochSeconds(0)).first().size)
        } finally {
            db.close()
        }
    }

    @Test
    fun `accounts saved before failed reset reads were stored count as read`() = runTest {
        oldDatabase().use { v7 ->
            VERSION_1_SCHEMA.forEach { v7.execSQL(it) }
            v7.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
            v7.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
            v7.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
            v7.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
            v7.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            v7.execSQL("ALTER TABLE windows ADD COLUMN expiresAtEpochMs INTEGER")
            v7.execSQL("ALTER TABLE windows ADD COLUMN isRecognised INTEGER NOT NULL DEFAULT 1")
            v7.execSQL("ALTER TABLE accounts ADD COLUMN resetsJson TEXT")
            VERSION_7_RESET_EVENTS.forEach(v7::execSQL)
            v7.execSQL(
                "INSERT INTO accounts (id, provider, label, resetsJson) " +
                    "VALUES ('a1', 'zai', 'a1', NULL)",
            )
            v7.execSQL("PRAGMA user_version = 7")
        }

        val db = openCurrent()
        try {
            val account = db.quotaDao().observeAccounts().first().single().account
            assertEquals("a1", account.id)
            assertEquals(false, account.resetsReadFailed)
        } finally {
            db.close()
        }
    }

    @Test
    fun `usage points saved before reset times were stored have none`() = runTest {
        oldDatabase().use { v8 ->
            VERSION_1_SCHEMA.forEach { v8.execSQL(it) }
            v8.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
            v8.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
            v8.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
            v8.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
            v8.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            v8.execSQL("ALTER TABLE windows ADD COLUMN expiresAtEpochMs INTEGER")
            v8.execSQL("ALTER TABLE windows ADD COLUMN isRecognised INTEGER NOT NULL DEFAULT 1")
            v8.execSQL("ALTER TABLE accounts ADD COLUMN resetsJson TEXT")
            VERSION_7_RESET_EVENTS.forEach(v8::execSQL)
            v8.execSQL(
                "ALTER TABLE accounts ADD COLUMN resetsReadFailed INTEGER NOT NULL DEFAULT 0",
            )
            v8.execSQL("INSERT INTO accounts (id, provider, label) VALUES ('a1', 'claude', 'a1')")
            v8.execSQL(
                "INSERT INTO usage_points (accountId, windowId, atEpochMs, usedPercent) " +
                    "VALUES ('a1', 'seven_day', 1700000000000, 42.5)",
            )
            v8.execSQL("PRAGMA user_version = 8")
        }

        val db = openCurrent()
        try {
            val point = db.quotaDao().observeHistory("a1", "seven_day").first().single()
            assertEquals(1_700_000_000_000L, point.atEpochMs)
            assertEquals(42.5, point.usedPercent)
            assertNull(point.resetsAtEpochMs)
        } finally {
            db.close()
        }
    }

    @Test
    fun `accounts saved before the Cursor link existed count as unlinked and as read`() = runTest {
        oldDatabase().use { v9 ->
            VERSION_1_SCHEMA.forEach { v9.execSQL(it) }
            v9.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
            v9.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
            v9.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
            v9.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
            v9.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            v9.execSQL("ALTER TABLE windows ADD COLUMN expiresAtEpochMs INTEGER")
            v9.execSQL("ALTER TABLE windows ADD COLUMN isRecognised INTEGER NOT NULL DEFAULT 1")
            v9.execSQL("ALTER TABLE accounts ADD COLUMN resetsJson TEXT")
            VERSION_7_RESET_EVENTS.forEach(v9::execSQL)
            v9.execSQL(
                "ALTER TABLE accounts ADD COLUMN resetsReadFailed INTEGER NOT NULL DEFAULT 0",
            )
            v9.execSQL("ALTER TABLE usage_points ADD COLUMN resetsAtEpochMs INTEGER")
            v9.execSQL("INSERT INTO accounts (id, provider, label) VALUES ('a1', 'grok', 'a1')")
            v9.execSQL("PRAGMA user_version = 9")
        }

        val db = openCurrent()
        try {
            val account = db.quotaDao().observeAccounts().first().single().account
            assertEquals("a1", account.id)
            assertEquals(false, account.cursorLinked)
            assertEquals(false, account.cursorReadFailed)
        } finally {
            db.close()
        }
    }

    @Test
    fun `windows saved before a second sign-in could add any are the account's own`() = runTest {
        oldDatabase().use { v10 ->
            VERSION_1_SCHEMA.forEach { v10.execSQL(it) }
            v10.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
            v10.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
            v10.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
            v10.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
            v10.execSQL("ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0")
            v10.execSQL("ALTER TABLE windows ADD COLUMN expiresAtEpochMs INTEGER")
            v10.execSQL("ALTER TABLE windows ADD COLUMN isRecognised INTEGER NOT NULL DEFAULT 1")
            v10.execSQL("ALTER TABLE accounts ADD COLUMN resetsJson TEXT")
            VERSION_7_RESET_EVENTS.forEach(v10::execSQL)
            v10.execSQL(
                "ALTER TABLE accounts ADD COLUMN resetsReadFailed INTEGER NOT NULL DEFAULT 0",
            )
            v10.execSQL("ALTER TABLE usage_points ADD COLUMN resetsAtEpochMs INTEGER")
            v10.execSQL("ALTER TABLE accounts ADD COLUMN cursorLinked INTEGER NOT NULL DEFAULT 0")
            v10.execSQL(
                "ALTER TABLE accounts ADD COLUMN cursorReadFailed INTEGER NOT NULL DEFAULT 0",
            )
            v10.execSQL("INSERT INTO accounts (id, provider, label) VALUES ('a1', 'grok', 'a1')")
            v10.execSQL(
                "INSERT INTO windows (accountId, windowId, position, label, kind, " +
                    "usedPercent, isUnlimited, isRecognised) " +
                    "VALUES ('a1', 'monthly', 0, 'Monthly', 'Monthly', 30.0, 0, 1)",
            )
            v10.execSQL("PRAGMA user_version = 10")
        }

        val db = openCurrent()
        try {
            val window = db.quotaDao().observeAccounts().first().single().windows.single()
            assertEquals("monthly", window.windowId)
            // The account's own window: it stays the one its headline describes.
            assertEquals(false, window.isSecondary)
        } finally {
            db.close()
        }
    }

    private fun openCurrent(): HeadroomDatabase = databaseAt(file)

    private companion object {
        const val NAME = "migration-test.db"

        /** The schema Room created for version 1, copied from its generated code. */
        val VERSION_1_SCHEMA =
            listOf(
                "CREATE TABLE IF NOT EXISTS `accounts` (`id` TEXT NOT NULL, " +
                    "`provider` TEXT NOT NULL, `label` TEXT NOT NULL, `planLabel` TEXT, " +
                    "`fetchedAtEpochMs` INTEGER, `lastError` TEXT, `balanceAmount` REAL, " +
                    "`balanceUnit` TEXT, PRIMARY KEY(`id`))",
                "CREATE TABLE IF NOT EXISTS `windows` (`accountId` TEXT NOT NULL, " +
                    "`windowId` TEXT NOT NULL, `position` INTEGER NOT NULL, " +
                    "`label` TEXT NOT NULL, `kind` TEXT NOT NULL, `usedPercent` REAL NOT NULL, " +
                    "`resetsAtEpochMs` INTEGER, `lengthSeconds` INTEGER, `groupLabel` TEXT, " +
                    "`isUnlimited` INTEGER NOT NULL, PRIMARY KEY(`accountId`, `windowId`), " +
                    "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE TABLE IF NOT EXISTS `usage_points` (`accountId` TEXT NOT NULL, " +
                    "`windowId` TEXT NOT NULL, `atEpochMs` INTEGER NOT NULL, " +
                    "`usedPercent` REAL NOT NULL, " +
                    "PRIMARY KEY(`accountId`, `windowId`, `atEpochMs`), " +
                    "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_usage_points_atEpochMs` " +
                    "ON `usage_points` (`atEpochMs`)",
                "CREATE TABLE IF NOT EXISTS room_master_table " +
                    "(id INTEGER PRIMARY KEY,identity_hash TEXT)",
                "INSERT OR REPLACE INTO room_master_table (id,identity_hash) " +
                    "VALUES(42, 'c9d7de0e82970a28b73024ef140953c2')",
            )

        /** The reset history table that version 7 added, copied from [HeadroomDatabase]. */
        val VERSION_7_RESET_EVENTS =
            listOf(
                "CREATE TABLE IF NOT EXISTS `reset_events` (" +
                    "`id` INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, " +
                    "`accountId` TEXT NOT NULL, `provider` TEXT NOT NULL, " +
                    "`poolId` TEXT NOT NULL, `poolLabel` TEXT NOT NULL, " +
                    "`kind` TEXT NOT NULL, `atEpochMs` INTEGER NOT NULL, " +
                    "`expiresAtEpochMs` INTEGER, `source` TEXT, " +
                    "`givenBackSession` REAL, `givenBackDaily` REAL, " +
                    "`givenBackWeekly` REAL, `givenBackMonthly` REAL, " +
                    "`givenBackEstimated` INTEGER NOT NULL, `attemptKey` TEXT, " +
                    "`settled` INTEGER NOT NULL, " +
                    "FOREIGN KEY(`accountId`) REFERENCES `accounts`(`id`) " +
                    "ON UPDATE NO ACTION ON DELETE CASCADE )",
                "CREATE INDEX IF NOT EXISTS `index_reset_events_accountId` " +
                    "ON `reset_events` (`accountId`)",
                "CREATE INDEX IF NOT EXISTS `index_reset_events_atEpochMs` " +
                    "ON `reset_events` (`atEpochMs`)",
                "CREATE UNIQUE INDEX IF NOT EXISTS `index_reset_events_attemptKey` " +
                    "ON `reset_events` (`attemptKey`)",
            )
    }
}
