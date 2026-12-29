package dev.sebastiano.headroom.hub.launcher

import java.security.GeneralSecurityException
import java.security.KeyFactory
import java.security.PublicKey
import java.security.Signature
import java.security.spec.X509EncodedKeySpec
import java.util.Base64

/** A file of a release, and its Ed25519 signature. */
internal class SignedFile(val content: ByteArray, val signature: ByteArray)

/**
 * Decides which new releases this launcher accepts.
 *
 * @param rootKey is the public half of the key that signs key lists.
 * @property launcher is the number of this launcher.
 */
internal class ReleaseTrust(rootKey: String, private val launcher: Int) {
    private val root = rootKey.toPublicKey()

    /**
     * The list to use from now on. An older list than [current] changes nothing, because it can
     * still have a key that was removed.
     */
    fun newerKeys(current: SignedFile, offered: SignedFile): SignedFile {
        val offeredKeys = read(offered)
        return if (offeredKeys.number > read(current).number) offered else current
    }

    /**
     * Reads a release that is newer than [acceptedBuild] and signed with one of the [keys].
     *
     * @throws ReleaseRefusedException if this launcher must not install it.
     */
    fun check(manifest: SignedFile, keys: SignedFile, acceptedBuild: Int): Manifest {
        if (read(keys).keys.none { manifest.isSignedBy(it.toPublicKey()) }) {
            refuse("No trusted key has signed the release.")
        }
        val release = manifest.content.toManifest()
        if (release.build <= acceptedBuild) {
            throw NotNewerException(
                "Build ${release.build} is not newer than build $acceptedBuild.",
            )
        }
        if (release.launcher > launcher) {
            refuse("Version ${release.version} needs a newer image or package of the hub.")
        }
        return release
    }

    private fun read(keys: SignedFile): KeyList {
        if (!keys.isSignedBy(root)) refuse("The root key has not signed the list of keys.")
        return keys.content.toKeyList()
    }
}

private fun SignedFile.isSignedBy(key: PublicKey): Boolean =
    try {
        Signature.getInstance(ALGORITHM).run {
            initVerify(key)
            update(content)
            verify(signature)
        }
    } catch (_: GeneralSecurityException) {
        // A signature with a wrong length or form.
        false
    }

private fun String.toPublicKey(): PublicKey =
    try {
        KeyFactory.getInstance(ALGORITHM)
            .generatePublic(X509EncodedKeySpec(Base64.getDecoder().decode(this)))
    } catch (error: IllegalArgumentException) {
        refuse("A key of the hub's releases is damaged.", error)
    } catch (error: GeneralSecurityException) {
        refuse("A key of the hub's releases is damaged.", error)
    }

private const val ALGORITHM = "Ed25519"
