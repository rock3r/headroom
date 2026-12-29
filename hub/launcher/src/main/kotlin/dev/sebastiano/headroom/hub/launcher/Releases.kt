package dev.sebastiano.headroom.hub.launcher

import java.io.IOException
import java.nio.file.Path
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.div
import kotlin.io.path.exists
import kotlin.io.path.fileSize
import kotlin.io.path.listDirectoryEntries
import kotlin.io.path.readBytes

/**
 * The archives of the servers that the launcher has checked.
 *
 * A release comes as a folder with five files: `release.txt`, `keys.txt`, a signature with the
 * ending `.sig` for each, and `server.zip`.
 */
internal class Releases(
    private val store: Path,
    private val trust: ReleaseTrust,
    private val disk: Disk,
) {
    private val keysFile = store / "keys"

    /**
     * Checks the release in [folder] and keeps its archive.
     *
     * @param failedBuild is refused too, before its archive is copied.
     * @throws ReleaseRefusedException if the hub must not install it.
     */
    fun take(folder: Path, acceptedBuild: Int, failedBuild: Int? = null): Installed =
        try {
            val keys = newestKeys(folder.readSigned("keys.txt"))
            val release = trust.check(folder.readSigned("release.txt"), keys, acceptedBuild)
            if (release.build == failedBuild) {
                refuse("Version ${release.version} did not work before.")
            }
            keep(folder / "server.zip", release)
        } catch (error: IOException) {
            refuse("The files of the release cannot be read or copied.", error)
        }

    /** Unpacks [version] again for each start, so a damaged folder is never used. */
    @OptIn(ExperimentalPathApi::class)
    fun unpack(version: Installed): Path {
        val target = store / "server"
        target.deleteRecursively()
        unpackServer(archive(version.build), version.size, version.sha256, target)
        return target
    }

    fun keepOnly(vararg versions: Installed) {
        val needed = versions.map { archive(it.build) }
        store.listDirectoryEntries("*.zip").filter { it !in needed }.forEach(disk::delete)
    }

    private fun keep(archive: Path, release: Manifest): Installed {
        // Before the copy, so a wrong file cannot fill the disk.
        if (archive.fileSize() != release.size) {
            refuse("The server's archive does not have the right size.")
        }
        val kept = archive(release.build)
        disk.copy(archive, kept)
        if (kept.sha256() != release.sha256) {
            disk.delete(kept)
            refuse("The server's archive is not the one that was released.")
        }
        return Installed(release.version, release.build, release.size, release.sha256)
    }

    /**
     * Saves a newer list before anything else is checked. It can remove a key, and that must hold
     * also when this release is refused.
     */
    private fun newestKeys(offered: SignedFile): SignedFile {
        val saved = savedKeys()
        val newest = trust.newerKeys(saved ?: offered, offered)
        if (newest !== saved) disk.write(keysFile, newest.signature + newest.content)
        return newest
    }

    /** One file for the list and its signature, so they always belong together. */
    private fun savedKeys(): SignedFile? {
        if (!keysFile.exists()) return null
        val saved = keysFile.readBytes()
        if (saved.size < SIGNATURE) refuse("The saved list of keys is damaged.")
        return SignedFile(saved.drop(SIGNATURE).toByteArray(), saved.copyOf(SIGNATURE))
    }

    private fun archive(build: Int) = store / "$build.zip"

    private fun Path.readSigned(name: String) =
        SignedFile((this / name).readSmall(), (this / "$name.sig").readSmall())

    private fun Path.readSmall(): ByteArray {
        if (fileSize() > MAX_FILE) refuse("A file of the release is too long.")
        return readBytes()
    }

    companion object {
        private const val SIGNATURE = 64

        fun open(store: Path, trust: ReleaseTrust, disk: Disk = RealDisk): Releases =
            Releases(store.createDirectories(), trust, disk)
    }
}
