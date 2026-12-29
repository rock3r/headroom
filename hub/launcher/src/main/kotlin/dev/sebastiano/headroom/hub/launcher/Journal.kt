package dev.sebastiano.headroom.hub.launcher

import java.nio.file.Path
import kotlin.io.path.exists
import kotlin.io.path.readText

/** A server whose archive the launcher has. The SHA-256 is enough to trust it again later. */
internal data class Installed(
    val version: String,
    val build: Int,
    val size: Long,
    val sha256: String,
)

/** How far an update came. After a power failure this decides which data is right. */
internal enum class Step {
    /** The copy of the database is complete. */
    BackupReady,
    /** The new version may have changed the database. */
    TrialStarted,
    /** The old data is back. The copy must never be used again. */
    RolledBack,
    /** The new version may have used the providers. The copy must never be used again. */
    Accepted,
}

/**
 * @property target is the version that this update installs.
 * @property backup is the SHA-256 of the database's copy.
 */
internal data class Update(
    val id: String,
    val target: Installed,
    val backup: String,
    val step: Step,
)

/**
 * What the launcher knows for certain.
 *
 * @property current is the last accepted version. No older one may ever start with this data.
 * @property update is the last update, or null before the first one.
 */
internal data class Journal(val current: Installed, val update: Update? = null) {
    /** The build that failed its trial and must not be tried again without a person. */
    val failedBuild: Int?
        get() = update?.takeIf { it.step == Step.RolledBack }?.target?.build
}

/** The launcher cannot start any server. A person must look at it. */
internal class LauncherException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** Keeps the [Journal] in one file, which is always replaced as a whole. */
internal class JournalFile(private val file: Path, private val disk: Disk) {
    fun read(): Journal? {
        if (!file.exists()) return null
        val lines = file.readText().removeSuffix("\n").split('\n')
        return try {
            check(lines.first() == KIND) { "Another kind of file" }
            val current = checkNotNull(lines.getOrNull(1)).toInstalled()
            Journal(current, lines.drop(2).takeIf { it.isNotEmpty() }?.toUpdate())
        } catch (error: IllegalArgumentException) {
            damaged(error)
        } catch (error: IllegalStateException) {
            damaged(error)
        }
    }

    fun write(journal: Journal) {
        val lines = buildList {
            add(KIND)
            add(journal.current.toLine())
            journal.update?.let {
                add(it.id)
                add(it.target.toLine())
                add(it.backup)
                add(it.step.name)
            }
        }
        disk.write(file, lines.joinToString("\n", postfix = "\n").encodeToByteArray())
    }

    private fun damaged(cause: Throwable): Nothing =
        throw LauncherException("The launcher's journal $file is damaged.", cause)

    private fun List<String>.toUpdate(): Update {
        check(size == FIELDS) { "Another number of lines" }
        val (id, target, backup, step) = this
        return Update(id, target.toInstalled(), backup, Step.valueOf(step))
    }

    private fun Installed.toLine() = "$version $build $size $sha256"

    private fun String.toInstalled(): Installed {
        val fields = split(' ')
        check(fields.size == FIELDS) { "Another number of words" }
        val (version, build, size, sha256) = fields
        return Installed(version, build.toInt(), size.toLong(), sha256)
    }

    private companion object {
        const val KIND = "headroom-hub-journal 1"

        /** Of a version, and of an update. */
        const val FIELDS = 4
    }
}
