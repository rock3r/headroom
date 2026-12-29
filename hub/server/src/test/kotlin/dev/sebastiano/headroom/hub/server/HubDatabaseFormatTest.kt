package dev.sebastiano.headroom.hub.server

import androidx.sqlite.SQLiteConnection
import androidx.sqlite.driver.bundled.BundledSQLiteDriver
import androidx.sqlite.execSQL
import java.nio.file.Path
import kotlin.io.path.Path
import kotlin.io.path.createDirectories
import kotlin.io.path.createDirectory
import kotlin.io.path.exists
import kotlin.io.path.readText
import kotlin.io.path.writeText
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

/**
 * Hubs keep their database when they update, so every format that a release had must still open.
 * `src/test/resources/database` has one file for each version, with the SQL that makes it. Some
 * tables come from `:core:storage`, so a change for the apps can change the hub's format too.
 */
class HubDatabaseFormatTest {
    @TempDir lateinit var temp: Path

    @Test
    fun `the format has not changed without a new version`() = runTest {
        val database = HubDatabase.open(temp)
        database.hubDao().rowCount()
        database.close()

        val (version, format) = connect(temp).use { it.version() to it.format() }
        val copy = Path("build/database-format/$version.sql")
        copy.parent.createDirectories()
        copy.writeText(format)
        val saved = FORMATS.resolve("$version.sql")
        val help =
            "If a release has version $version, give HubDatabase a new version and a migration. " +
                "Then copy hub/server/$copy to hub/server/$FORMATS."
        assertTrue(saved.exists(), "$saved is missing. $help")
        assertEquals(saved.readText(), format, help)
    }

    @Test
    fun `opens the database of every version`() = runTest {
        val versions =
            generateSequence(1) { it + 1 }.takeWhile { FORMATS.resolve("$it.sql").exists() }
        assertTrue(versions.any(), "There are no formats in $FORMATS.")
        versions.forEach { version ->
            val folder = temp.resolve("$version").createDirectory()
            connect(folder).use { old ->
                val statements = FORMATS.resolve("$version.sql").readText().split(END)
                statements.filter { it.isNotBlank() }.forEach { old.execSQL(it) }
                old.execSQL("INSERT INTO hub_values (name, value) VALUES ('kept', 'yes')")
                old.execSQL(
                    "INSERT INTO devices (id, name, tokenHash, addedAt, seenAt, wrongNumbers) " +
                        "VALUES ('mac', 'Studio', 'hash', 1, 2, 0)",
                )
            }

            // Room compares the tables with the code when it opens them.
            val database = HubDatabase.open(folder)
            assertEquals("yes", database.hubDao().value("kept"), "version $version")
            // A device from before version 2 may still make changes.
            assertEquals(false, database.deviceDao().byId("mac")?.readOnly, "version $version")
            database.close()
        }
    }

    private fun connect(folder: Path): SQLiteConnection =
        BundledSQLiteDriver().open(folder.resolve(HubDatabase.NAME).toString())

    private fun SQLiteConnection.version(): Int = texts("PRAGMA user_version").single().toInt()

    /** Tables come before their indices. The hash is how Room knows its own format. */
    private fun SQLiteConnection.format(): String {
        val objects =
            texts(
                "SELECT sql FROM sqlite_master WHERE sql IS NOT NULL AND name NOT LIKE 'sqlite_%' " +
                    "ORDER BY type DESC, name",
            )
        val hash = texts("SELECT identity_hash FROM room_master_table").single()
        val room = "INSERT INTO room_master_table (id, identity_hash) VALUES (42, '$hash')"
        return (objects + room + "PRAGMA user_version = ${version()}").joinToString("") { it + END }
    }

    private fun SQLiteConnection.texts(query: String): List<String> =
        prepare(query).use { statement ->
            buildList { while (statement.step()) add(statement.getText(0)) }
        }

    private companion object {
        const val END = ";\n"
        val FORMATS = Path("src/test/resources/database")
    }
}
