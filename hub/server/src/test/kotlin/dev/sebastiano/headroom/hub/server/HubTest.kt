package dev.sebastiano.headroom.hub.server

import androidx.room3.useReaderConnection
import dev.sebastiano.headroom.hub.protocol.HelloCheck
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import java.net.InetAddress
import java.net.ServerSocket
import java.nio.file.Files
import java.nio.file.Path
import java.util.Base64
import java.util.concurrent.TimeUnit
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

class HubTest {
    @TempDir lateinit var temp: Path

    private val data
        get() = temp.resolve("data")

    @Test
    fun `answers hello over https with its own certificate`() = runTest {
        Hub.start(config(), hubVersion = HubVersion("1.8.0", 10)).use { hub ->
            val client = HubClient(hub.port)
            val response = client.get(HubProtocol.HELLO_PATH)
            val hello = HubJson.decodeFromString<HubHello>(response.body())
            assertEquals(
                HelloCheck.Compatible,
                hello.check(HubProtocol.VERSION, hub.identity.hubId),
            )
            assertEquals("1.8.0", hello.hubVersion)
            assertFalse(hello.canUpdate)
            assertEquals(hub.identity.certificate, client.certificate)
        }
    }

    @Test
    fun `its certificate has a p256 key and is short enough for macos`() = runTest {
        Hub.start(config()).use { hub ->
            val certificate = hub.identity.certificate
            assertEquals("SHA256withECDSA", certificate.sigAlgName)
            assertEquals("EC", certificate.publicKey.algorithm)
            val days =
                TimeUnit.MILLISECONDS.toDays(
                    certificate.notAfter.time - certificate.notBefore.time,
                )
            assertTrue(days <= 825, "$days days")
            assertTrue(Regex("([0-9A-F]{2}:){31}[0-9A-F]{2}").matches(hub.identity.fingerprint))
        }
    }

    @Test
    fun `is the same hub after a restart`() = runTest {
        val first = Hub.start(config()).use { it.identity }
        val second = Hub.start(config()).use { it.identity }
        assertEquals(first.hubId, second.hubId)
        assertEquals(first.fingerprint, second.fingerprint)
    }

    @Test
    fun `never makes a master key and leaves no trace without one`() = runTest {
        val config = config().copy(keyFile = temp.resolve("missing"))
        assertFailsWith<HubStartException> { Hub.start(config) }
        assertFalse(Files.exists(config.keyFile))
        assertFalse(Files.exists(data))
    }

    @Test
    fun `refuses a master key that is too short and does not repeat it`() = runTest {
        val key = Base64.getEncoder().encodeToString(ByteArray(16) { 9 })
        Files.writeString(temp.resolve("short"), key)
        val error =
            assertFailsWith<HubStartException> {
                Hub.start(config().copy(keyFile = temp.resolve("short")))
            }
        assertFalse(key in error.stackTraceToString())
    }

    @Test
    fun `changes nothing with the wrong master key`() = runTest {
        val first = Hub.start(config()).use { it.identity }
        val before = Files.readAllBytes(data.resolve(HubDatabase.NAME))
        assertFailsWith<HubStartException> { Hub.start(config(keyByte = 2)) }
        assertContentEquals(before, Files.readAllBytes(data.resolve(HubDatabase.NAME)))
        assertEquals(first.hubId, Hub.start(config()).use { it.identity.hubId })
    }

    @Test
    fun `a second hub cannot use the same folder`() = runTest {
        Hub.start(config()).use { assertFailsWith<HubStartException> { Hub.start(config()) } }
    }

    @Test
    fun `the folder is free again when the start fails at the port`() = runTest {
        ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { taken ->
            assertFailsWith<HubStartException> {
                Hub.start(config().copy(port = taken.localPort))
            }
        }
        Hub.start(config()).close()
    }

    @Test
    fun `no file has the private key or the master key`() = runTest {
        val key = Hub.start(config()).use { it.identity.privateKey.encoded }
        val saved = Files.list(data).use { files -> files.map(Files::readAllBytes).toList() }
        assertTrue(saved.isNotEmpty())
        saved.forEach { file ->
            assertFalse(file.contains(key.takeLast(32)))
            assertFalse(file.contains(List(MASTER_KEY_BYTES) { 1 }))
        }
    }

    @Test
    fun `the database keeps what it saved after a power failure`() = runTest {
        Files.createDirectories(data)
        val database = HubDatabase.open(data)
        val synchronous = database.useReaderConnection { connection ->
            connection.usePrepared("PRAGMA synchronous") {
                it.step()
                it.getLong(0)
            }
        }
        database.close()
        assertEquals(FULL, synchronous)
    }

    @Test
    fun `its version is the version of the apps`() {
        val version = readHubVersion()
        assertTrue(Regex("""\d+\.\d+\.\d+""").matches(version.name), version.name)
        assertTrue(version.build > 0)
    }

    private fun config(keyByte: Byte = 1): HubConfig {
        val file = temp.resolve("key-$keyByte")
        val key = ByteArray(MASTER_KEY_BYTES) { keyByte }
        Files.writeString(file, Base64.getEncoder().encodeToString(key) + "\n")
        return HubConfig(data, file, host = "127.0.0.1", port = 0)
    }

    private companion object {
        /** SQLite's number for `synchronous=FULL`. */
        const val FULL = 2L
    }
}

internal fun ByteArray.contains(part: List<Byte>): Boolean =
    toList().windowed(part.size).any { it == part }
