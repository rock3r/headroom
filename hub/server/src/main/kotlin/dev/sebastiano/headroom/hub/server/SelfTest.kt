package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import io.ktor.server.application.Application
import java.io.IOException
import java.security.KeyStore
import javax.net.ssl.SSLContext
import javax.net.ssl.TrustManagerFactory
import kotlinx.serialization.SerializationException

private const val OWN_ADDRESS = "127.0.0.1"
private const val READ_LIMIT_MILLIS = 20_000

/**
 * Asks the hub's own pages and API for an answer, over HTTPS and with the real certificate. For
 * this time only, a second server listens on a random port that only this machine can reach.
 *
 * @throws HubStartException if an answer is wrong.
 */
internal suspend fun testAnswers(identity: HubIdentity, module: Application.() -> Unit) {
    val server = hubServer(identity, OWN_ADDRESS, port = 0, module)
    try {
        server.start(wait = false)
        val port = server.engine.resolvedConnectors().first().port
        val hello = HubJson.decodeFromString<HubHello>(ask(identity, port, HubProtocol.HELLO_PATH))
        if (hello.hubId != identity.hubId) throw HubStartException("The hub's answer is wrong.")
        ask(identity, port, "/")
    } catch (error: IOException) {
        throw HubStartException("The hub does not answer its own test.", error)
    } catch (error: SerializationException) {
        throw HubStartException("The hub's answer is wrong.", error)
    } finally {
        server.stop(gracePeriodMillis = 0, timeoutMillis = 0)
    }
}

/** @return the content of the page. */
private fun ask(identity: HubIdentity, port: Int, path: String): String {
    trusting(identity).socketFactory.createSocket(OWN_ADDRESS, port).use { socket ->
        socket.soTimeout = READ_LIMIT_MILLIS
        val request =
            listOf("GET $path HTTP/1.1", "Host: $OWN_ADDRESS:$port", "Connection: close", "", "")
        socket.outputStream.write(request.joinToString("\r\n").encodeToByteArray())
        socket.outputStream.flush()
        val answer = socket.inputStream.readBytes().decodeToString()
        val status = answer.substringBefore("\r\n").split(' ').getOrNull(1)
        // The first page may lead to another one.
        if (status == null || status.first() !in "23") {
            throw HubStartException("The hub answers its own test with the status $status.")
        }
        return answer.substringAfter("\r\n\r\n")
    }
}

/** Accepts the hub's own certificate and no other. */
private fun trusting(identity: HubIdentity): SSLContext {
    val store =
        KeyStore.getInstance(KeyStore.getDefaultType()).apply {
            load(null, null)
            setCertificateEntry("hub", identity.certificate)
        }
    val trust =
        TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm()).apply {
            init(store)
        }
    return SSLContext.getInstance("TLS").apply { init(null, trust.trustManagers, null) }
}
