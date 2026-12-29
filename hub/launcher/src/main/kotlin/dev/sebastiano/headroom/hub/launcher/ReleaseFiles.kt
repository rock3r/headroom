package dev.sebastiano.headroom.hub.launcher

/** A release that must not be used. The message is for the log. */
internal open class ReleaseRefusedException(message: String, cause: Throwable? = null) :
    Exception(message, cause)

/** The hub already has this release or a newer one. */
internal class NotNewerException(message: String) : ReleaseRefusedException(message)

/**
 * The keys that may sign new releases. The root key signs this list.
 *
 * @property number grows with each new list. A launcher never goes back to a lower one.
 * @property keys are public Ed25519 keys, as X.509 in Base64.
 */
internal data class KeyList(val number: Int, val keys: List<String>)

/**
 * What a release says about itself. A release key signs it.
 *
 * @property build decides which release is newer. The version name is only for people.
 * @property launcher is the oldest launcher that can run this server.
 * @property size and [sha256] belong to the archive with the server.
 */
internal data class Manifest(
    val version: String,
    val build: Int,
    val launcher: Int,
    val size: Long,
    val sha256: String,
)

internal fun ByteArray.toKeyList(): KeyList {
    val fields = readFields("headroom-hub-keys 1")
    return KeyList(fields.number("number"), fields.all("key")).also { fields.expectNothingElse() }
}

internal fun ByteArray.toManifest(): Manifest {
    val fields = readFields("headroom-hub-release 1")
    val version = fields.one("version")
    if (!VERSION.matches(version)) refuse("The version of the release is not valid.")
    val sha256 = fields.one("sha256")
    if (!SHA256.matches(sha256)) refuse("The SHA-256 of the release is not valid.")
    return Manifest(
            version,
            fields.number("build"),
            fields.number("launcher"),
            fields.number("size").toLong(),
            sha256,
        )
        .also { fields.expectNothingElse() }
}

/**
 * Both files are text: a first line with the kind of file, then `name=value` lines. The first line
 * makes sure that nobody can use the signature of one kind of file for the other.
 */
private fun ByteArray.readFields(kind: String): Fields {
    if (size > MAX_FILE) refuse("A file of the release is too long.")
    val lines = decodeToString().removeSuffix("\n").split('\n')
    if (lines.first() != kind) refuse("A file of the release does not start with \"$kind\".")
    return Fields(
        lines.drop(1).map { line ->
            if ('=' !in line) refuse("A file of the release has a line without a value.")
            line.substringBefore('=') to line.substringAfter('=')
        },
    )
}

/** Each field must be there, and nothing that this launcher does not know. */
private class Fields(private val all: List<Pair<String, String>>) {
    private val read = mutableSetOf<String>()

    fun all(name: String): List<String> {
        read += name
        return all.filter { it.first == name }.map { it.second }
    }

    fun one(name: String): String =
        all(name).singleOrNull() ?: refuse("The release must have exactly one \"$name\".")

    fun number(name: String): Int =
        one(name).takeIf(NUMBER::matches)?.toIntOrNull()
            ?: refuse("\"$name\" of the release is not a number.")

    fun expectNothingElse() {
        val unknown = all.firstOrNull { it.first !in read } ?: return
        refuse("This launcher does not know \"${unknown.first}\" in a release.")
    }
}

internal fun refuse(why: String, cause: Throwable? = null): Nothing =
    throw ReleaseRefusedException(why, cause)

internal const val MAX_FILE = 16 * 1024
private val VERSION = Regex("[0-9A-Za-z][0-9A-Za-z.-]{0,39}")
private val SHA256 = Regex("[0-9a-f]{64}")
private val NUMBER = Regex("[1-9][0-9]*")
