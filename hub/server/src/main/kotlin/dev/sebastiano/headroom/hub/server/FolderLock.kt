package dev.sebastiano.headroom.hub.server

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions

/** Keeps a second hub away from the data folder. The system ends it when the hub's process ends. */
internal class FolderLock private constructor(private val channel: FileChannel) : AutoCloseable {
    /** Also releases the lock. */
    override fun close(): Unit = channel.close()

    companion object {
        /** Makes the folder, for the hub's own user only, when it is not there. */
        fun acquire(folder: Path): FolderLock {
            val channel =
                try {
                    if (!Files.isDirectory(folder)) {
                        val ownerOnly = PosixFilePermissions.fromString("rwx------")
                        Files.createDirectories(
                            folder,
                            PosixFilePermissions.asFileAttribute(ownerOnly),
                        )
                    }
                    FileChannel.open(folder.resolve("hub.lock"), CREATE, WRITE)
                } catch (error: IOException) {
                    throw HubStartException("The hub cannot write to its folder, $folder.", error)
                }
            val lock =
                try {
                    channel.tryLock()
                } catch (_: OverlappingFileLockException) {
                    null
                }
            if (lock == null) {
                channel.close()
                throw HubStartException("Another hub is already using the folder $folder.")
            }
            return FolderLock(channel)
        }
    }
}
