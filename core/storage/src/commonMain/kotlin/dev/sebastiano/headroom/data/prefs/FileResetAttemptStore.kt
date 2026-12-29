package dev.sebastiano.headroom.data.prefs

import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptStore
import okio.FileSystem
import okio.IOException
import okio.Path

/**
 * The reset attempts, in a JSON file, for the iOS and Mac apps, where Android uses
 * SharedPreferences. A write goes to a temporary file first and then replaces the old one, so a
 * crash cannot leave half a file. A file that is missing or cannot be read holds nothing.
 */
public class FileResetAttemptStore(
    private val path: Path,
    private val fileSystem: FileSystem = FileSystem.SYSTEM,
) : ResetAttemptStore {
    override fun load(): List<ResetAttempt> =
        try {
            if (!fileSystem.exists(path)) emptyList()
            else ResetAttemptsCodec.decode(fileSystem.read(path) { readUtf8() })
        } catch (_: IOException) {
            emptyList()
        }

    /** @throws IOException when [load] would leave out what it cannot read. */
    public fun checkReadable() {
        if (!fileSystem.exists(path)) return
        val text = fileSystem.read(path) { readUtf8() }
        if (!ResetAttemptsCodec.canDecode(text)) throw IOException("$path is damaged")
    }

    override fun save(attempts: List<ResetAttempt>): Boolean =
        try {
            path.parent?.let(fileSystem::createDirectories)
            val temporary = path.parent?.div("${path.name}.tmp") ?: error("$path has no folder")
            fileSystem.write(temporary) { writeUtf8(ResetAttemptsCodec.encode(attempts)) }
            fileSystem.atomicMove(temporary, path)
            true
        } catch (_: IOException) {
            false
        }
}
