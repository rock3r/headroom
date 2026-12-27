package dev.sebastiano.headroom.hub.server

import androidx.room3.useReaderConnection
import dev.sebastiano.headroom.hub.protocol.HelloCheck
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import java.net.InetAddress
import java.net.ServerSocket
import java.net.Socket
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import java.nio.file.Path
import java.security.cert.X509Certificate
import java.util.Base64
import java.util.concurrent.TimeUnit
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager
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
        Hub.start(config(), hubVersion = "1.8.0").use { hub ->
            val (certificate, response) = get(hub.port, HubProtocol.HELLO_PATH)
            val hello = HubJson.decodeFromString<HubHello>(response.body())
            assertEquals(
                HelloCheck.Compatible,
                hello.check(HubProtocol.VERSION, hub.identity.hubId),
            )
            assertEquals("1.8.0", hello.hubVersion)
            assertFalse(hello.canUpdate)
            assertEquals(hub.identity.certificate, certificate)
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
        assertTrue(Regex("""\d+\.\d+\.\d+""").matches(readHubVersion()), readHubVersion())
    }

    private fun config(keyByte: Byte = 1): HubConfig {
        val file = temp.resolve("key-$keyByte")
        val key = ByteArray(MASTER_KEY_BYTES) { keyByte }
        Files.writeString(file, Base64.getEncoder().encodeToString(key) + "\n")
        return HubConfig(data, file, host = "127.0.0.1", port = 0)
    }

    private fun get(port: Int, path: String): Pair<X509Certificate, HttpResponse<String>> {
        val trust = RecordingTrustManager()
        val ssl = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
        HttpClient.newBuilder().sslContext(ssl).build().use { client ->
            val request = HttpRequest.newBuilder(URI("https://127.0.0.1:$port$path")).build()
            val response = client.send(request, HttpResponse.BodyHandlers.ofString())
            return trust.seen.single() to response
        }
    }

    private companion object {
        /** SQLite's number for `synchronous=FULL`. */
        const val FULL = 2L
    }
}

private fun ByteArray.contains(part: List<Byte>): Boolean =
    toList().windowed(part.size).any { it == part }

/** Accepts any server, and remembers its certificate. */
private class RecordingTrustManager : X509ExtendedTrustManager() {
    val seen = mutableSetOf<X509Certificate>()

    override fun checkServerTrusted(
        chain: Array<X509Certificate>,
        type: String,
        engine: SSLEngine,
    ) {
        seen += chain.single()
    }

    override fun checkServerTrusted(chain: Array<X509Certificate>, type: String, socket: Socket) =
        error("Not used")

    override fun checkServerTrusted(chain: Array<X509Certificate>, type: String) = error("Not used")

    override fun checkClientTrusted(
        chain: Array<X509Certificate>,
        type: String,
        engine: SSLEngine,
    ) = error("Not used")

    override fun checkClientTrusted(chain: Array<X509Certificate>, type: String, socket: Socket) =
        error("Not used")

    override fun checkClientTrusted(chain: Array<X509Certificate>, type: String) = error("Not used")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}
