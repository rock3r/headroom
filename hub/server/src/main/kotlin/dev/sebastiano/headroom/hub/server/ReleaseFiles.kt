package dev.sebastiano.headroom.hub.server

import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse.BodyHandlers
import java.nio.file.Files
import java.nio.file.Path
import java.time.Duration
import kotlin.io.path.ExperimentalPathApi
import kotlin.io.path.createDirectories
import kotlin.io.path.deleteRecursively
import kotlin.io.path.exists
import kotlin.io.path.outputStream
import kotlin.io.path.readBytes
import kotlin.io.path.writeBytes

/** The version of a hub. Only [build] decides which one is newer. */
internal data class HubVersion(val name: String, val build: Int)

/** Where the files of the newest release are. */
internal fun interface ReleaseSource {
    /** Opens the file with this [name], for example `release.txt`. */
    @Throws(IOException::class) fun open(name: String): InputStream
}

/** Something that the user can solve. The message tells them how. */
internal class UpdateProblem(message: String) : IOException(message)

/**
 * What the hub reads from `release.txt` to offer a release. It does not check the signature. The
 * launcher does that, because it must not trust the server that it replaces.
 *
 * @property text the whole file, so the launcher gets the one that the hub has read.
 */
internal class OfferedRelease
private constructor(val version: HubVersion, val size: Long, val text: ByteArray) {
    companion object {
        private val VERSION = Regex("[0-9A-Za-z][0-9A-Za-z.-]{0,39}")

        /** @throws IOException if this is not a release. */
        fun read(text: ByteArray): OfferedRelease {
            val lines = text.decodeToString().lines()
            fun field(name: String) =
                lines.firstOrNull { it.startsWith("$name=") }?.substringAfter('=')
            val version = field("version")?.takeIf(VERSION::matches)
            val build = field("build")?.toIntOrNull()
            val size = field("size")?.toLongOrNull()
            if (
                lines.first() != "headroom-hub-release 1" ||
                    version == null ||
                    build == null ||
                    size == null
            ) {
                throw IOException("The file of the newest release is not valid.")
            }
            return OfferedRelease(HubVersion(version, build), size, text)
        }
    }
}

/** The files of the newest release on GitHub, or at another [address] in a test. */
internal class WebReleases(private val address: String = ADDRESS) : ReleaseSource {
    // The files are on another server, and GitHub leads there. This never leads from HTTPS to HTTP.
    private val http =
        HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NORMAL)
            .connectTimeout(TIMEOUT)
            .build()

    override fun open(name: String): InputStream {
        val request = HttpRequest.newBuilder(URI("$address$name")).timeout(TIMEOUT).build()
        val answer = http.send(request, BodyHandlers.ofInputStream())
        if (answer.statusCode() != OK) {
            answer.body().close()
            throw IOException("The answer for $name was ${answer.statusCode()}.")
        }
        return answer.body()
    }

    private companion object {
        const val ADDRESS =
            "https://github.com/rock3r/headroom/releases/latest/download/headroom-hub-"
        const val OK = 200
        val TIMEOUT: Duration = Duration.ofSeconds(30)
    }
}

/**
 * The folder where the launcher finds a downloaded release. The files get this name only when all
 * of them are there.
 */
@OptIn(ExperimentalPathApi::class)
internal class OfferedFolder(launcherFolder: Path) {
    private val folder = launcherFolder.resolve("offered")
    private val unfinished = launcherFolder.resolve("offered.new")

    /** The release that is still there. The launcher has then not installed it. */
    fun leftover(): OfferedRelease? {
        val file = folder.resolve(RELEASE)
        return if (file.exists()) OfferedRelease.read(file.readBytes()) else null
    }

    fun clear() {
        folder.deleteRecursively()
        unfinished.deleteRecursively()
    }

    fun download(release: OfferedRelease, source: ReleaseSource) {
        clear()
        try {
            fill(release, source)
            Files.move(unfinished, folder)
        } finally {
            // A part of an archive must not fill the disk. After the move it is not there.
            unfinished.deleteRecursively()
        }
    }

    private fun fill(release: OfferedRelease, source: ReleaseSource) {
        unfinished.createDirectories()
        // The archive, the launcher's copy of it, its unpacked files and a copy of the data.
        if (Files.getFileStore(unfinished).usableSpace / COPIES < release.size) {
            throw UpdateProblem("The disk of the hub does not have enough free space.")
        }
        unfinished.resolve(RELEASE).writeBytes(release.text)
        listOf("$RELEASE.sig", KEYS, "$KEYS.sig").forEach { name ->
            unfinished.resolve(name).writeBytes(source.readSmall(name))
        }
        source.open(ARCHIVE).use { input ->
            unfinished.resolve(ARCHIVE).outputStream().use { input.copyUpTo(release.size, it) }
        }
    }

    companion object {
        const val RELEASE = "release.txt"
        private const val KEYS = "keys.txt"
        private const val ARCHIVE = "server.zip"
        private const val COPIES = 4
    }
}

internal fun ReleaseSource.readSmall(name: String): ByteArray {
    val bytes = open(name).use { it.readNBytes(MAX_SMALL_FILE + 1) }
    if (bytes.size > MAX_SMALL_FILE) throw IOException("$name is too long.")
    return bytes
}

private fun InputStream.copyUpTo(limit: Long, output: OutputStream) {
    val buffer = ByteArray(DEFAULT_BUFFER_SIZE)
    var left = limit
    while (true) {
        val count = read(buffer)
        if (count < 0) return
        left -= count
        if (left < 0) throw IOException("The archive is longer than the release says.")
        output.write(buffer, 0, count)
    }
}

/** The launcher accepts no longer ones. */
private const val MAX_SMALL_FILE = 16 * 1024
