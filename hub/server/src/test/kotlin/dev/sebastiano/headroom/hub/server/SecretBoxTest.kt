package dev.sebastiano.headroom.hub.server

import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertFalse
import kotlin.test.assertNull

class SecretBoxTest {
    private val box = SecretBox(ByteArray(MASTER_KEY_BYTES) { 1 })
    private val secret = "a secret".encodeToByteArray()

    @Test
    fun `opens what it sealed`() {
        val sealed = box.seal(SecretType.CertificateKey, "a", secret)
        assertContentEquals(secret, box.open(SecretType.CertificateKey, "a", sealed))
    }

    @Test
    fun `seals the same secret differently each time`() {
        val first = box.seal(SecretType.CertificateKey, "a", secret)
        val second = box.seal(SecretType.CertificateKey, "a", secret)
        assertFalse(first.contentEquals(second))
    }

    @Test
    fun `does not open a secret that was moved to another record`() {
        val sealed = box.seal(SecretType.CertificateKey, "a", secret)
        assertNull(box.open(SecretType.CertificateKey, "b", sealed))
        assertNull(box.open(SecretType.KeyCheck, "a", sealed))
    }

    @Test
    fun `does not open a secret with another key or one that changed`() {
        val sealed = box.seal(SecretType.CertificateKey, "a", secret)
        val other = SecretBox(ByteArray(MASTER_KEY_BYTES) { 2 })
        assertNull(other.open(SecretType.CertificateKey, "a", sealed))
        sealed.indices.forEach { index ->
            val changed = sealed.copyOf().also { it[index] = (it[index] + 1).toByte() }
            assertNull(box.open(SecretType.CertificateKey, "a", changed))
        }
        assertNull(box.open(SecretType.CertificateKey, "a", sealed.copyOf(5)))
    }
}
