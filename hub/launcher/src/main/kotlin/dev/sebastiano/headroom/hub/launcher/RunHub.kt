package dev.sebastiano.headroom.hub.launcher

import java.io.IOException
import java.nio.channels.FileChannel
import java.nio.channels.FileLock
import java.nio.channels.OverlappingFileLockException
import java.nio.file.Files
import java.nio.file.Path
import java.nio.file.StandardOpenOption.CREATE
import java.nio.file.StandardOpenOption.WRITE
import java.nio.file.attribute.PosixFilePermissions
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.UUID
import java.util.concurrent.atomic.AtomicReference
import kotlin.io.path.readText
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.TimeSource

/** Grows when a server needs something new from the launcher. */
internal const val LAUNCHER_VERSION: Int = 1

/** A server that has lost its launcher finishes its requests first, as after `finish`. */
private val PATIENCE = 5.minutes
private const val LOCK_PAUSE_MILLIS = 100L

/**
 * Runs the hub until it ends or the host stops it.
 *
 * @param rootKey is a file with the public key that signs key lists, as X.509 in Base64.
 * @param bundled has the release that came with the image or package.
 * @param environment is for the launcher and for the server.
 * @return the exit code for the host.
 */
internal fun runHub(rootKey: Path, bundled: Path, environment: Map<String, String>): Int =
    try {
        val data =
            environment.path("HEADROOM_HUB_DATA", "STATE_DIRECTORY")
                ?: throw LauncherException("Set HEADROOM_HUB_DATA to the hub's data folder.")
        val folder = privateFolder(data.resolve("launcher"))
        // Released when this process ends.
        val lock = lock(folder.resolve("lock"))
        try {
            awaitLastServer(data, PATIENCE)
            launcher(rootKey.readText().trim(), bundled, data, folder, environment).run()
        } finally {
            lock.channel().close()
        }
    } catch (error: LauncherException) {
        log(error.message.orEmpty())
        1
    } catch (error: ReleaseRefusedException) {
        log(error.message.orEmpty())
        1
    } catch (error: IOException) {
        log("The launcher cannot read or write its files: $error")
        1
    }

private fun launcher(
    rootKey: String,
    bundled: Path,
    data: Path,
    folder: Path,
    environment: Map<String, String>,
): Launcher {
    val releases = Releases.open(folder, ReleaseTrust(rootKey, LAUNCHER_VERSION))
    // The server runs in another folder, where a relative path would mean something else.
    val absolute =
        listOf("HEADROOM_HUB_DATA", "HEADROOM_HUB_KEY_FILE").mapNotNull { name ->
            environment.path(name)?.let { name to it.toString() }
        }
    val running = AtomicReference<RunningServer>()
    val servers = Servers { version, trial ->
        val proof = if (trial) UUID.randomUUID().toString() else null
        ServerProcess.start(releases.unpack(version), environment + absolute, proof)
            .also(running::set)
    }
    // The host stops only the launcher. The server must save what it is doing.
    Runtime.getRuntime().addShutdownHook(Thread { running.get()?.finish() })
    val updates =
        Updates(
            JournalFile(folder.resolve("journal"), RealDisk),
            HubData(data, folder, RealDisk),
            servers,
            newId = { UUID.randomUUID().toString() },
        )
    return Launcher(releases, updates, servers, bundled, folder.resolve("offered"), ::log)
}

private fun Map<String, String>.path(vararg names: String): Path? =
    names
        .firstNotNullOfOrNull { name -> this[name]?.takeIf(String::isNotBlank) }
        ?.let { Path.of(it).toAbsolutePath().normalize() }

private fun privateFolder(folder: Path): Path {
    val ownerOnly = PosixFilePermissions.fromString("rwx------")
    return Files.createDirectories(folder, PosixFilePermissions.asFileAttribute(ownerOnly))
}

/**
 * When a launcher is killed, its server ends a little later, and can use the database until then.
 * After this, no such server can begin to use it: with the lock, a server first checks that its own
 * launcher is still there.
 */
internal fun awaitLastServer(data: Path, patience: Duration) {
    val end = TimeSource.Monotonic.markNow() + patience
    var isFirst = true
    while (true) {
        val lock = tryLock(data.resolve("hub.lock"))
        if (lock != null) return lock.channel().close()
        if (isFirst) log("Waiting for the last server to end.")
        isFirst = false
        if (end.hasPassedNow())
            throw LauncherException("Another hub already uses this data folder.")
        Thread.sleep(LOCK_PAUSE_MILLIS)
    }
}

private fun lock(file: Path): FileLock =
    tryLock(file) ?: throw LauncherException("Another hub already uses this data folder.")

/** @return null when another process has the lock. */
private fun tryLock(file: Path): FileLock? {
    val channel = FileChannel.open(file, CREATE, WRITE)
    val lock =
        try {
            channel.tryLock()
        } catch (_: OverlappingFileLockException) {
            null
        }
    if (lock == null) channel.close()
    return lock
}

/** Where the server's log goes too. */
private fun log(line: String) {
    val time = LocalDateTime.now().format(DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss"))
    System.err.println("$time INFO launcher - $line")
}
