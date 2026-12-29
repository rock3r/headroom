package dev.sebastiano.headroom.hub.launcher

import java.util.Base64
import kotlin.test.assertContains
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertSame
import org.junit.jupiter.api.Test

class ReleaseTrustTest {
    private val root = newKeys()
    private val releaseKey = newKeys()
    private val trust = ReleaseTrust(root.text, launcher = 2)
    private val keys = root.sign(keyList(3, releaseKey))

    @Test
    fun `a newer release with a trusted signature is accepted`() {
        val release = trust.check(releaseKey.sign(manifest(build = 11)), keys, acceptedBuild = 10)
        assertEquals(Manifest("1.8.0", 11, 1, 1234, "ab".repeat(32)), release)
    }

    @Test
    fun `each key of the list may sign`() {
        val next = newKeys()
        val both = root.sign(keyList(4, releaseKey, next))
        assertEquals(11, trust.check(next.sign(manifest()), both, 10).build)
        assertEquals(11, trust.check(releaseKey.sign(manifest()), both, 10).build)
    }

    @Test
    fun `a release with another signature is refused`() {
        refused("No trusted key") { trust.check(newKeys().sign(manifest()), keys, 10) }
        refused("No trusted key") { trust.check(root.sign(manifest()), keys, 10) }
        val changed = SignedFile(manifest(12).encodeToByteArray(), sign().signature)
        refused("No trusted key") { trust.check(changed, keys, 10) }
        for (signature in listOf(ByteArray(0), ByteArray(64), sign().signature + 0)) {
            val broken = SignedFile(sign().content, signature)
            refused("No trusted key") { trust.check(broken, keys, 10) }
        }
    }

    @Test
    fun `a release with a removed key is refused`() {
        val without = root.sign(keyList(4, newKeys()))
        refused("No trusted key") { trust.check(sign(), without, 10) }
        refused("No trusted key") { trust.check(sign(), root.sign(keyList(4)), 10) }
    }

    @Test
    fun `a list that the root key has not signed is refused`() {
        val forged = releaseKey.sign(keyList(9, releaseKey))
        refused("root key") { trust.newerKeys(keys, forged) }
        refused("root key") { trust.newerKeys(forged, keys) }
        refused("root key") { trust.check(sign(), forged, 10) }
    }

    @Test
    fun `only a list with a higher number replaces the current one`() {
        val newer = root.sign(keyList(4, newKeys()))
        assertSame(newer, trust.newerKeys(keys, newer))
        assertSame(newer, trust.newerKeys(newer, keys))
        val sameNumber = root.sign(keyList(3, newKeys()))
        assertSame(keys, trust.newerKeys(keys, sameNumber))
    }

    @Test
    fun `a release that is not newer is refused`() {
        refused("Build 11 is not newer than build 11") { trust.check(sign(), keys, 11) }
        refused("not newer") { trust.check(sign(), keys, 12) }
    }

    @Test
    fun `a release that needs a newer launcher is refused`() {
        assertEquals(2, trust.check(releaseKey.sign(manifest(launcher = 2)), keys, 10).launcher)
        refused("needs a newer image or package") {
            trust.check(releaseKey.sign(manifest(launcher = 3)), keys, 10)
        }
    }

    @Test
    fun `one kind of file does not pass as the other`() {
        // The same key signs both, which must never happen, and is still not enough.
        val own = ReleaseTrust(releaseKey.text, launcher = 2)
        refused("does not start with") { own.newerKeys(keysOf(), sign()) }
        refused("does not start with") { own.check(keysOf(), keysOf(), 10) }
    }

    @Test
    fun `a manifest with anything unexpected is refused`() {
        val good = manifest()
        val bad =
            mapOf(
                manifest(more = "extra=1\n") to "does not know \"extra\"",
                manifest(more = "build=12\n") to "exactly one \"build\"",
                manifest(more = "\n") to "line without a value",
                good.replace("build=11\n", "") to "exactly one \"build\"",
                good.replace("build=11", "build=-1") to "\"build\" of the release is not",
                good.replace("build=11", "build=011") to "\"build\" of the release is not",
                good.replace("build=11", "build=99999999999") to "\"build\" of the release is not",
                good.replace("1.8.0", "../1.8.0") to "version of the release",
                good.replace("abab", "ABAB") to "SHA-256 of the release",
                good.replace("release 1", "release 2") to "does not start with",
                manifest(more = "extra=${"x".repeat(20_000)}\n") to "too long",
            )
        for ((text, why) in bad) refused(why) { trust.check(releaseKey.sign(text), keys, 10) }
    }

    @Test
    fun `a list with a damaged key is refused`() {
        for (key in listOf("***", Base64.getEncoder().encodeToString(ByteArray(44)))) {
            val damaged = root.sign(keyList(4) + "key=$key\n")
            refused("damaged") { trust.check(sign(), damaged, 10) }
        }
    }

    private fun sign() = releaseKey.sign(manifest())

    private fun keysOf() = releaseKey.sign(keyList(3, releaseKey))

    private fun refused(why: String, block: () -> Unit) {
        assertContains(assertFailsWith<ReleaseRefusedException> { block() }.message!!, why)
    }
}
