package dev.sebastiano.headroom.hub.launcher

import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.Signature
import java.util.Base64

/** Keys that exist only during a test. */
internal fun newKeys(): KeyPair = KeyPairGenerator.getInstance("Ed25519").generateKeyPair()

internal val KeyPair.text: String
    get() = Base64.getEncoder().encodeToString(public.encoded)

internal fun KeyPair.sign(content: String): SignedFile {
    val bytes = content.encodeToByteArray()
    val signature =
        Signature.getInstance("Ed25519").run {
            initSign(private)
            update(bytes)
            sign()
        }
    return SignedFile(bytes, signature)
}

internal fun keyList(number: Int, vararg keys: KeyPair): String =
    "headroom-hub-keys 1\nnumber=$number\n" + keys.joinToString("") { "key=${it.text}\n" }

internal fun manifest(build: Int = 11, launcher: Int = 1, more: String = ""): String =
    """
    headroom-hub-release 1
    version=1.8.0
    build=$build
    launcher=$launcher
    size=1234
    sha256=${"ab".repeat(32)}
    """
        .trimIndent() + "\n" + more
