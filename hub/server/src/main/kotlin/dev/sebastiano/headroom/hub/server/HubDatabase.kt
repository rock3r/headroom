package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Database
import androidx.room3.Entity
import androidx.room3.Insert
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Room
import androidx.room3.RoomDatabase
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.room3.migration.Migration
import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import dev.sebastiano.headroom.data.db.AccountEntity
import dev.sebastiano.headroom.data.db.AccountOrderDao
import dev.sebastiano.headroom.data.db.QuotaDao
import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.data.db.UsagePointEntity
import dev.sebastiano.headroom.data.db.WindowEntity
import java.nio.file.Path
import kotlin.coroutines.CoroutineContext
import kotlinx.coroutines.Dispatchers

/** One value that the hub has only once, and that is not secret. */
@Entity(tableName = "hub_values")
internal class HubValueEntity(@PrimaryKey val name: String, val value: String)

/** One secret, encrypted by [SecretBox] before it gets here. */
@Entity(tableName = "secrets", primaryKeys = ["type", "id"])
internal class SecretEntity(val type: String, val id: String, val sealed: ByteArray)

@Dao
internal interface HubDao {
    @Query("SELECT value FROM hub_values WHERE name = :name")
    suspend fun value(name: String): String?

    @Query("SELECT sealed FROM secrets WHERE type = :type AND id = :id")
    suspend fun secret(type: String, id: String): ByteArray?

    @Query("SELECT (SELECT COUNT(*) FROM hub_values) + (SELECT COUNT(*) FROM secrets)")
    suspend fun rowCount(): Int

    @Insert suspend fun insertValues(values: List<HubValueEntity>)

    @Insert suspend fun insertSecrets(secrets: List<SecretEntity>)

    /** Saves all of it or nothing, so a hub that stops at first start begins again. */
    @Transaction
    suspend fun insertAll(values: List<HubValueEntity>, secrets: List<SecretEntity>) {
        insertValues(values)
        insertSecrets(secrets)
    }

    @Upsert suspend fun upsertValues(values: List<HubValueEntity>)

    @Upsert suspend fun upsertSecrets(secrets: List<SecretEntity>)

    @Query("DELETE FROM secrets WHERE type = :type AND id = :id")
    suspend fun deleteSecret(type: String, id: String)

    /** Like [insertAll], but takes the place of what has the same key. */
    @Transaction
    suspend fun replaceAll(values: List<HubValueEntity>, secrets: List<SecretEntity>) {
        upsertValues(values)
        upsertSecrets(secrets)
    }
}

/** The apps' queries. Room makes the code for them here, because this is another database. */
@Dao internal interface HubQuotaDao : QuotaDao

/** Like [HubQuotaDao]. */
@Dao internal interface HubAccountOrderDao : AccountOrderDao

/** The hub's own tables, and those that the apps have for accounts and their history. */
@Database(
    entities =
        [
            HubValueEntity::class,
            SecretEntity::class,
            DeviceEntity::class,
            CredentialEntity::class,
            AccountEntity::class,
            WindowEntity::class,
            UsagePointEntity::class,
            ResetEventEntity::class,
            ResetAttemptEntity::class,
            ResetAskEntity::class,
            NoticeEntity::class,
            MoveEntity::class,
            MovedEventEntity::class,
            UncheckedAccountEntity::class,
        ],
    // Hubs keep their database when they update, so each change needs a new version and a
    // migration. HubDatabaseFormatTest notices a change.
    version = 2,
    exportSchema = false,
)
internal abstract class HubDatabase : RoomDatabase() {
    abstract fun hubDao(): HubDao

    abstract fun deviceDao(): DeviceDao

    abstract fun credentialDao(): CredentialDao

    abstract fun signInDao(): SignInDao

    abstract fun resetAttemptDao(): ResetAttemptDao

    abstract fun resetAskDao(): ResetAskDao

    abstract fun noticeDao(): NoticeDao

    abstract fun moveDao(): MoveDao

    abstract fun quotaDao(): HubQuotaDao

    abstract fun accountOrderDao(): HubAccountOrderDao

    companion object {
        const val NAME = "hub.db"

        /** Version 2 adds devices that are read-only. All others may do what they could before. */
        private val MIGRATION_1_2 =
            object : Migration(1, 2) {
                override suspend fun migrate(connection: SQLiteConnection) {
                    connection.execSQL(
                        "ALTER TABLE devices ADD COLUMN readOnly INTEGER NOT NULL DEFAULT 0",
                    )
                }
            }

        fun open(folder: Path, io: CoroutineContext = Dispatchers.IO): HubDatabase =
            Room.databaseBuilder<HubDatabase>(name = folder.resolve(NAME).toString())
                .setDriver(BundledSQLiteDriver())
                // Room runs this mode with `synchronous=FULL`, and write-ahead logging with less.
                // What the hub saves must survive a power failure.
                .setJournalMode(JournalMode.TRUNCATE)
                .setQueryCoroutineContext(io)
                .addMigrations(MIGRATION_1_2)
                .build()
    }
}
