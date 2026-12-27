package dev.sebastiano.headroom.data.db

import androidx.room3.ConstructedBy
import androidx.room3.Database
import androidx.room3.RoomDatabase
import androidx.room3.RoomDatabaseConstructor
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.execSQL

/**
 * The apps' database. Headroom Hub has the same tables in its own database, with its own version
 * and migrations: a change to an entity here needs a migration there too.
 */
@Database(
    entities =
        [
            AccountEntity::class,
            WindowEntity::class,
            UsagePointEntity::class,
            ResetEventEntity::class,
        ],
    version = 13,
    exportSchema = false,
)
@ConstructedBy(HeadroomDatabaseConstructor::class)
internal abstract class HeadroomDatabase : RoomDatabase() {
    abstract fun quotaDao(): QuotaDao

    abstract fun accountOrderDao(): AccountOrderDao

    companion object {
        /** Version 2 adds the name the user gives an account. */
        val MIGRATION_1_2: Migration =
            object : Migration(1, 2) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE accounts ADD COLUMN nickname TEXT")
                }
            }

        /** Version 3 adds a window's used and limit amounts, such as AI credits, and their unit. */
        val MIGRATION_2_3: Migration =
            object : Migration(2, 3) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE windows ADD COLUMN usedAmount REAL")
                    connection.execSQL("ALTER TABLE windows ADD COLUMN limitAmount REAL")
                    connection.execSQL("ALTER TABLE windows ADD COLUMN amountUnit TEXT")
                }
            }

        /**
         * Version 4 adds the account's place in the user's list. Existing accounts keep the order
         * they were added in.
         */
        val MIGRATION_3_4: Migration =
            object : Migration(3, 4) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "ALTER TABLE accounts ADD COLUMN position INTEGER NOT NULL DEFAULT 0",
                    )
                    connection.execSQL(
                        "UPDATE accounts SET position = " +
                            "(SELECT COUNT(*) FROM accounts AS earlier " +
                            "WHERE earlier.rowid < accounts.rowid)",
                    )
                }
            }

        /**
         * Version 5 adds when a credit expires, and whether the app recognises a window. Existing
         * windows are all recognised and have no expiry.
         */
        val MIGRATION_4_5: Migration =
            object : Migration(4, 5) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE windows ADD COLUMN expiresAtEpochMs INTEGER")
                    connection.execSQL(
                        "ALTER TABLE windows ADD COLUMN isRecognised INTEGER NOT NULL DEFAULT 1",
                    )
                }
            }

        /**
         * Version 6 stores the usage-limit resets read in the last sync. Existing accounts have
         * none.
         */
        val MIGRATION_5_6: Migration =
            object : Migration(5, 6) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE accounts ADD COLUMN resetsJson TEXT")
                }
            }

        /** Version 7 adds the history of usage-limit resets that were used or expired. */
        val MIGRATION_6_7: Migration =
            object : Migration(6, 7) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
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
                    )
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_reset_events_accountId` " +
                            "ON `reset_events` (`accountId`)",
                    )
                    connection.execSQL(
                        "CREATE INDEX IF NOT EXISTS `index_reset_events_atEpochMs` " +
                            "ON `reset_events` (`atEpochMs`)",
                    )
                    connection.execSQL(
                        "CREATE UNIQUE INDEX IF NOT EXISTS `index_reset_events_attemptKey` " +
                            "ON `reset_events` (`attemptKey`)",
                    )
                }
            }

        /**
         * Version 8 stores whether the last sync could not read the resets. Existing accounts count
         * as read.
         */
        val MIGRATION_7_8: Migration =
            object : Migration(7, 8) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "ALTER TABLE accounts ADD COLUMN resetsReadFailed INTEGER NOT NULL DEFAULT 0",
                    )
                }
            }

        /**
         * Version 9 stores when a window was due to reset with each usage point, so history
         * compaction can split points into reset periods. Existing points have none.
         */
        val MIGRATION_8_9: Migration =
            object : Migration(8, 9) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "ALTER TABLE usage_points ADD COLUMN resetsAtEpochMs INTEGER",
                    )
                }
            }

        /**
         * Version 10 stores whether a second Cursor sign-in is linked to a Grok account, and
         * whether the last sync could not read its usage. Existing accounts count as unlinked and
         * as read.
         */
        val MIGRATION_9_10: Migration =
            object : Migration(9, 10) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "ALTER TABLE accounts ADD COLUMN cursorLinked INTEGER NOT NULL DEFAULT 0",
                    )
                    connection.execSQL(
                        "ALTER TABLE accounts ADD COLUMN cursorReadFailed INTEGER NOT NULL DEFAULT 0",
                    )
                }
            }

        /** Version 11 remembers which windows a second sign-in added. */
        val MIGRATION_10_11: Migration =
            object : Migration(10, 11) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "ALTER TABLE windows ADD COLUMN isSecondary INTEGER NOT NULL DEFAULT 0",
                    )
                }
            }

        /** Version 12 remembers what makes up a window several products share. */
        val MIGRATION_11_12: Migration =
            object : Migration(11, 12) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL("ALTER TABLE windows ADD COLUMN partsJson TEXT")
                }
            }

        /** Version 13 remembers which accounts' own window already counts their Cursor usage. */
        val MIGRATION_12_13: Migration =
            object : Migration(12, 13) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "ALTER TABLE accounts ADD COLUMN sharesCursorPool INTEGER NOT NULL DEFAULT 0",
                    )
                }
            }

        /** Every migration, oldest first. */
        val MIGRATIONS: List<Migration> =
            listOf(
                MIGRATION_1_2,
                MIGRATION_2_3,
                MIGRATION_3_4,
                MIGRATION_4_5,
                MIGRATION_5_6,
                MIGRATION_6_7,
                MIGRATION_7_8,
                MIGRATION_8_9,
                MIGRATION_9_10,
                MIGRATION_10_11,
                MIGRATION_11_12,
                MIGRATION_12_13,
            )

        /** The database file's name, the same on every platform. */
        const val NAME = "headroom.db"
    }
}

/** Adds every migration, so a database of any older version opens. */
internal fun RoomDatabase.Builder<HeadroomDatabase>.addAllMigrations():
    RoomDatabase.Builder<HeadroomDatabase> = apply {
    HeadroomDatabase.MIGRATIONS.forEach { addMigrations(it) }
}

/** Room generates the actual for each target. */
@Suppress("KotlinNoActualForExpect")
internal expect object HeadroomDatabaseConstructor : RoomDatabaseConstructor<HeadroomDatabase> {
    override fun initialize(): HeadroomDatabase
}
