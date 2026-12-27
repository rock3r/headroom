package dev.sebastiano.headroom.hub.server

import java.net.Socket
import java.net.URI
import java.net.URLEncoder
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.SSLEngine
import javax.net.ssl.X509ExtendedTrustManager

/** Calls a hub on this machine as a browser does, with the address that [host] says. */
internal class HubClient(private val port: Int, private val host: String = "127.0.0.1:$port") {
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
        origin: String? = "https://$host",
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

    private fun send(
        path: String,
        headers: Map<String, String>,
        method: HttpRequest.Builder.() -> Unit,
    ): HttpResponse<String> {
        val request = HttpRequest.newBuilder(URI("https://127.0.0.1:$port$path")).apply(method)
        (mapOf("Host" to host) + headers).forEach(request::setHeader)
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
