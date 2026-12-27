package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubDevicePaths
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.NumberRequest
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefused
import dev.sebastiano.headroom.hub.protocol.PairRequest
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

/** The real connections: HTTPS with the hub's own certificate, without redirects or proxies. */
public class NetworkHubConnector : HubConnector {
    override fun connect(address: HubAddress, fingerprint: String): HubConnection =
        NetworkHubConnection(address, fingerprint)
}

private class NetworkHubConnection(override val address: HubAddress, fingerprint: String) :
    HubConnection {
    @Volatile private var sawOtherCertificate = false

    private val http =
        pinnedHttpClient(fingerprint, onOtherCertificate = { sawOtherCertificate = true }) {
            expectSuccess = false
            followRedirects = false
            install(HttpTimeout) {
                connectTimeoutMillis = timeout.inWholeMilliseconds
                requestTimeoutMillis = timeout.inWholeMilliseconds
            }
        }

    override suspend fun hello(): HubAnswer<HubHello> =
        call(HttpMethod.Get, HubProtocol.HELLO_PATH) { HubJson.decodeFromString(it) }

    override suspend fun pair(request: PairRequest): HubAnswer<PairAnswer> =
        call(
            HttpMethod.Post,
            HubDevicePaths.PAIR,
            {
                contentType(ContentType.Application.Json)
                setBody(HubJson.encodeToString(request))
            },
        ) {
            HubJson.decodeFromString(it)
        }

    override suspend fun device(token: String): HubAnswer<HubDevice> =
        call(HttpMethod.Get, HubDevicePaths.DEVICE, { bearerAuth(token) }) {
            HubJson.decodeFromString(it)
        }

    override suspend fun confirm(token: String, number: String): HubAnswer<NumberAnswer> =
        call(
            HttpMethod.Post,
            HubDevicePaths.NUMBER,
            {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                setBody(HubJson.encodeToString(NumberRequest(number)))
            },
        ) {
            HubJson.decodeFromString(it)
        }

    override suspend fun leave(token: String): HubAnswer<Unit> =
        call(HttpMethod.Delete, HubDevicePaths.DEVICE, { bearerAuth(token) }) {}

    override fun close(): Unit = http.close()

    private suspend fun <T> call(
        method: HttpMethod,
        path: String,
        configure: HttpRequestBuilder.() -> Unit = {},
        read: (String) -> T,
    ): HubAnswer<T> {
        sawOtherCertificate = false
        return try {
            val response =
                http.request("https://$address$path") {
                    this.method = method
                    configure()
                }
            answer(response, read)
        } catch (_: IOException) {
            noAnswer()
        } catch (_: CancellationException) {
            // URLSession reports a refused certificate as a cancelled request. That is not the
            // same as a caller that has gone.
            currentCoroutineContext().ensureActive()
            noAnswer()
        } catch (_: SerializationException) {
            HubAnswer.NotAHub
        }
    }

    private suspend fun <T> answer(response: HttpResponse, read: (String) -> T): HubAnswer<T> {
        val text = response.bodyAsText()
        return when (response.status) {
            HttpStatusCode.OK,
            HttpStatusCode.NoContent -> HubAnswer.Ok(read(text))
            HttpStatusCode.Unauthorized -> HubAnswer.UnknownDevice
            HttpStatusCode.Forbidden ->
                HubAnswer.CodeRefused(HubJson.decodeFromString<PairRefused>(text).reason)
            else -> HubAnswer.NotAHub
        }
    }

    private fun noAnswer(): HubAnswer<Nothing> =
        if (sawOtherCertificate) HubAnswer.OtherCertificate else HubAnswer.Unreachable

    private companion object {
        val timeout = 10.seconds
    }
}

/**
 * A client that accepts a server only when the SHA-256 of its certificate is [fingerprint], in
 * small hex digits. It does not look at the name or the dates. For any other certificate it calls
 * [onOtherCertificate], and the request fails.
 */
internal expect fun pinnedHttpClient(
    fingerprint: String,
    onOtherCertificate: () -> Unit,
    configure: HttpClientConfig<*>.() -> Unit,
): HttpClient
