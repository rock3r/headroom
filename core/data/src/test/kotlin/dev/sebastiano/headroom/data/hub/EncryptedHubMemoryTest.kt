package dev.sebastiano.headroom.data.hub

import dev.sebastiano.headroom.data.account.CredentialCipher
import java.io.File
import java.security.GeneralSecurityException
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Rule
import org.junit.rules.TemporaryFolder

@OptIn(ExperimentalCoroutinesApi::class)
class EncryptedHubMemoryTest {
    @get:Rule val folder = TemporaryFolder()

    /** Reversible and obviously not plain text, which is all the memory needs. */
    private class XorCipher(var isBroken: Boolean = false) : CredentialCipher {
        var uses = 0

        override fun encrypt(plain: ByteArray, associatedData: ByteArray): ByteArray {
            uses++
            if (isBroken) throw GeneralSecurityException("No key")
            return plain.map { (it.toInt() xor associatedData.size).toByte() }.toByteArray()
        }

        override fun decrypt(encrypted: ByteArray, associatedData: ByteArray) =
            encrypt(encrypted, associatedData)
    }

    private val cipher = XorCipher()
    private lateinit var file: File
    private lateinit var memory: EncryptedHubMemory

    @BeforeTest
    fun setUp() {
        file = File(folder.root, "hub")
        memory = EncryptedHubMemory(file, cipher)
    }

    @Test
    fun `it keeps the connection for the next start and forgets it`() {
        assertTrue(memory.save("""{"token":"a secret"}"""))
        assertFalse("a secret" in file.readText())
        assertEquals("""{"token":"a secret"}""", EncryptedHubMemory(file, cipher).load())
        assertTrue(memory.clear())
        assertNull(memory.load())
        assertTrue(memory.clear())
    }

    @Test
    fun `an app without a hub does not wait for the key at its start`() {
        assertNull(memory.load())
        assertEquals(0, cipher.uses)
    }

    @Test
    fun `it says when it cannot keep the connection, and starts without one it cannot read`() {
        memory.save("the connection")
        cipher.isBroken = true
        assertNull(memory.load())
        assertFalse(memory.save("another one"))
        cipher.isBroken = false
        assertEquals("the connection", memory.load())
        assertFalse(EncryptedHubMemory(File(file, "in a file"), cipher).save("nowhere to go"))
    }

    @Test
    fun `the connection outlives a turn of the screen but not a phone in the pocket`() = runTest {
        val isVisible = MutableStateFlow(false)
        val follows = isVisible.lingering(backgroundScope)
        runCurrent()
        assertFalse(follows.value)
        isVisible.value = true
        runCurrent()
        assertTrue(follows.value)

        isVisible.value = false
        advanceTimeBy(2.seconds)
        assertTrue(follows.value)
        isVisible.value = true
        advanceTimeBy(60.seconds)
        assertTrue(follows.value)

        isVisible.value = false
        advanceTimeBy(6.seconds)
        assertFalse(follows.value)
    }
}
