package dev.sebastiano.headroom.hub.server

import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.cert.X509Certificate
import java.util.stream.Stream
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/**
 * Calls a hub on this machine as a browser does. With a [host], it says that it wanted that
 * address. Without one it adds no `Host` header by itself, because over HTTP/2 a browser does not
 * either.
 */
internal class HubClient(private val port: Int, private val host: String? = null) {
    private val trust = RecordingTrustManager()
    private val http =
        HttpClient.newBuilder()
            .sslContext(SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) })
            .build()

    val certificate: X509Certificate
        get() = trust.seen.single()

    fun get(path: String, vararg headers: Pair<String, String>): HttpResponse<String> =
        send(path, headers.toMap()) { GET() }

    fun post(
        path: String,
        form: Map<String, String>,
        headers: Map<String, String> = emptyMap(),
        origin: String? = "https://${host ?: "127.0.0.1:$port"}",
    ): HttpResponse<String> {
        val body =
            form.entries.joinToString("&") { (name, value) ->
                "$name=${URLEncoder.encode(value, Charsets.UTF_8)}"
            }
        val type = mapOf("Content-Type" to "application/x-www-form-urlencoded")
        val from = origin?.let { mapOf("Origin" to it) }.orEmpty()
        return send(path, headers + type + from) {
            POST(HttpRequest.BodyPublishers.ofString(body))
        }
    }

    fun postJson(
        path: String,
        json: String,
        vararg headers: Pair<String, String>,
    ): HttpResponse<String> =
        send(path, mapOf("Content-Type" to "application/json") + headers) {
            POST(HttpRequest.BodyPublishers.ofString(json))
        }

    fun delete(path: String, vararg headers: Pair<String, String>): HttpResponse<String> =
        send(path, headers.toMap()) { DELETE() }

    fun sendJson(
        method: String,
        path: String,
        json: String,
        vararg headers: Pair<String, String>,
    ): HttpResponse<String> =
        send(path, mapOf("Content-Type" to "application/json") + headers) {
            method(method, HttpRequest.BodyPublishers.ofString(json))
        }

    /** The lines of an answer that does not end by itself. */
    fun lines(path: String, vararg headers: Pair<String, String>): HttpResponse<Stream<String>> {
        val request = HttpRequest.newBuilder(URI("https://127.0.0.1:$port$path"))
        headers.forEach { (name, value) -> request.header(name, value) }
        return http.send(request.build(), HttpResponse.BodyHandlers.ofLines())
    }

    private fun send(
        path: String,
        headers: Map<String, String>,
        method: HttpRequest.Builder.() -> Unit,
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("https://127.0.0.1:$port$path")).apply(method)
        host?.let { request.setHeader("Host", it) }
        headers.forEach(request::setHeader)
        return http.send(request.build(), HttpResponse.BodyHandlers.ofString())
    }
}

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
