package dev.sebastiano.headroom.hub.client

import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.engine.okhttp.OkHttp
import java.net.Proxy
import java.security.MessageDigest
import java.security.cert.Certificate
import java.security.cert.CertificateException
import java.security.cert.X509Certificate
import javax.net.ssl.SSLContext
import javax.net.ssl.X509TrustManager

internal actual fun pinnedHttpClient(
    fingerprint: String,
    onOtherCertificate: () -> Unit,
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient {
    val trust = PinnedTrustManager(fingerprint, onOtherCertificate)
    val context = SSLContext.getInstance("TLS").apply { init(null, arrayOf(trust), null) }
    return HttpClient(OkHttp) {
        configure()
        engine {
            config {
                sslSocketFactory(context.socketFactory, trust)
                // The certificate says who the hub is. Its address can be any.
                hostnameVerifier { _, session ->
                    session.peerCertificates.firstOrNull()?.sha256() == fingerprint
                }
                proxy(Proxy.NO_PROXY)
                followRedirects(false)
                followSslRedirects(false)
                // Pairing must not send its code a second time by itself.
                retryOnConnectionFailure(false)
            }
        }
    }
}

internal actual fun publicHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient =
    HttpClient(OkHttp) {
        configure()
        engine {
            config {
                followRedirects(false)
                followSslRedirects(false)
                retryOnConnectionFailure(false)
            }
        }
    }

// Lint warns because most own trust managers accept too much. This one accepts one certificate.
@Suppress("CustomX509TrustManager")
private class PinnedTrustManager(
    private val fingerprint: String,
    private val onOtherCertificate: () -> Unit,
) : X509TrustManager {
    override fun checkServerTrusted(chain: Array<X509Certificate>, authType: String) {
        if (chain.firstOrNull()?.sha256() != fingerprint) {
            onOtherCertificate()
            throw CertificateException("Not the certificate of the paired hub")
        }
    }

    override fun checkClientTrusted(chain: Array<X509Certificate>, authType: String): Unit =
        throw CertificateException("This is not a server")

    override fun getAcceptedIssuers(): Array<X509Certificate> = emptyArray()
}

private fun Certificate.sha256(): String =
    MessageDigest.getInstance("SHA-256").digest(encoded).toHexString()
