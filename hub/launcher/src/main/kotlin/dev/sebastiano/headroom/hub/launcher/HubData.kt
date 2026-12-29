package dev.sebastiano.headroom.hub.launcher

import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.listDirectoryEntries

/** The server's database, seen from outside. Only for a time when no server runs. */
internal class HubData(private val folder: Path, private val copies: Path, private val disk: Disk) {
    private val database = folder.resolve("hub.db")

    /**
     * Copies the database for the update with this [id].
     *
     * @return the SHA-256 of the copy.
     */
    fun backUp(id: String): String {
        if (!database.exists()) refuse("There is no database to copy yet.")
        // SQLite puts its own files right when the server starts. A copy without them is damaged.
        if (leftovers.any { it.exists() && it.fileSize() > 0 }) {
            refuse("The server has not closed its database.")
        }
        val original = database.sha256()
        try {
            disk.copy(database, copy(id))
        } catch (error: IOException) {
            refuse("The database cannot be copied. The disk may be full.", error)
        }
        if (copy(id).sha256() != original) refuse("The copy of the database is damaged.")
        return original
    }

    /** Can run again after a failure at any point. */
    fun restore(id: String, sha256: String) {
        val copy = copy(id)
        if (!copy.exists() || copy.sha256() != sha256) {
            throw LauncherException("The copy of the database in $copy is missing or damaged.")
        }
        // First, because SQLite could apply them to the old data.
        leftovers.forEach(disk::delete)
        disk.copy(copy, database)
    }

    /** Removes the copies of older updates, and what a failure has left. */
    fun keepOnly(id: String) =
        copies.listDirectoryEntries("hub-*").filter { it != copy(id) }.forEach(disk::delete)

    private fun copy(id: String) = copies.resolve("hub-$id.db")

    private val leftovers
        get() = listOf("-wal", "-shm", "-journal").map { folder.resolve("hub.db$it") }
}
