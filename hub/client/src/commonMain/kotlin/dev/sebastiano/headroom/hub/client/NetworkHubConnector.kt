package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.AccountChange
import dev.sebastiano.headroom.hub.protocol.AccountOrder
import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubDevicePaths
import dev.sebastiano.headroom.hub.protocol.HubHello
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.HubLivePaths
import dev.sebastiano.headroom.hub.protocol.HubMovePaths
import dev.sebastiano.headroom.hub.protocol.HubNoticePaths
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.HubResetPaths
import dev.sebastiano.headroom.hub.protocol.HubSignInPaths
import dev.sebastiano.headroom.hub.protocol.HubUpdate
import dev.sebastiano.headroom.hub.protocol.LiveHistory
import dev.sebastiano.headroom.hub.protocol.LiveNotices
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.NumberAnswer
import dev.sebastiano.headroom.hub.protocol.NumberRequest
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefused
import dev.sebastiano.headroom.hub.protocol.PairRequest
import dev.sebastiano.headroom.hub.protocol.RefreshRequest
import dev.sebastiano.headroom.hub.protocol.ResetRefusal
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInProof
import io.ktor.client.HttpClient
import io.ktor.client.HttpClientConfig
import io.ktor.client.plugins.HttpResponseValidator
import io.ktor.client.plugins.HttpTimeout
import io.ktor.client.plugins.HttpTimeoutConfig
import io.ktor.client.plugins.defaultRequest
import io.ktor.client.plugins.timeout
import io.ktor.client.request.HttpRequestBuilder
import io.ktor.client.request.bearerAuth
import io.ktor.client.request.header
import io.ktor.client.request.parameter
import io.ktor.client.request.prepareGet
import io.ktor.client.request.request
import io.ktor.client.request.setBody
import io.ktor.client.statement.HttpResponse
import io.ktor.client.statement.bodyAsChannel
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpMethod
import io.ktor.http.HttpStatusCode
import io.ktor.http.contentType
import io.ktor.http.encodedPath
import io.ktor.utils.io.ByteReadChannel
import io.ktor.utils.io.readLine
import kotlin.concurrent.Volatile
import kotlin.coroutines.cancellation.CancellationException
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.channelFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withContext
import kotlinx.io.IOException
import kotlinx.serialization.SerializationException

/**
 * The real connections. In the hub's network: HTTPS with the hub's own certificate, without
 * redirects or proxies. Outside: HTTPS as to any website, with the service token.
 */
public class NetworkHubConnector : HubConnector {
    override fun connect(address: HubAddress, fingerprint: String): HubConnection =
        NetworkHubConnection(address) { onOtherCertificate, configure ->
            pinnedHttpClient(fingerprint, onOtherCertificate, configure)
        }

    override fun connect(outside: OutsideAccess, hubId: String): HubConnection =
        NetworkHubConnection(outside.address, isOutside = true) { _, configure ->
            publicHttpClient {
                configure()
                goThrough(outside, hubId)
            }
        }
}

/**
 * Sends the service token, and takes no answer that is not from the hub. Cloudflare Access answers
 * `401` too, and the app must not think then that the hub has removed this device.
 */
internal fun HttpClientConfig<*>.goThrough(outside: OutsideAccess, hubId: String) {
    defaultRequest {
        header(OutsideAccess.ID_HEADER, outside.clientId)
        header(OutsideAccess.SECRET_HEADER, outside.clientSecret)
    }
    HttpResponseValidator {
        validateResponse {
            if (it.headers[HubProtocol.HUB_HEADER] != hubId) throw IOException("Not from the hub")
        }
    }
}

/** @param open makes the client. It calls its first argument for a wrong certificate. */
internal class NetworkHubConnection(
    override val address: HubAddress,
    override val isOutside: Boolean = false,
    private val compute: CoroutineDispatcher = Dispatchers.Default,
    open: (onOtherCertificate: () -> Unit, configure: HttpClientConfig<*>.() -> Unit) -> HttpClient,
) : HubConnection {
    private val guarded = Guard()

    private val http =
        open({ guarded.sawOtherCertificate = true }) {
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

    // On Apple systems Ktor reads the answer on another thread, and only a channel may cross.
    override fun live(token: String): Flow<HubAnswer<LiveState>> = channelFlow {
        val end = guarded {
            val request =
                http.prepareGet("https://$address${HubLivePaths.EVENTS}") {
                    bearerAuth(token)
                    timeout {
                        requestTimeoutMillis = HttpTimeoutConfig.INFINITE_TIMEOUT_MS
                        socketTimeoutMillis = longestSilence.inWholeMilliseconds
                    }
                }
            request.execute { response ->
                if (response.status == HttpStatusCode.OK) {
                    response.bodyAsChannel().events().collect {
                        send(HubAnswer.Ok(HubJson.decodeFromString<LiveState>(it)))
                    }
                    HubAnswer.Unreachable
                } else {
                    // Only the problem counts here.
                    answer(response) { error("Not a state") }
                }
            }
        }
        send(end)
    }

    override suspend fun send(token: String, request: HubRequest): HubAnswer<Boolean> = guarded {
        val response =
            http.request("https://$address") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                describe(request)
            }
        when (response.status) {
            HttpStatusCode.NoContent -> HubAnswer.Ok(true)
            HttpStatusCode.BadRequest,
            HttpStatusCode.Forbidden,
            HttpStatusCode.NotFound -> HubAnswer.Ok(false)
            else -> answer(response) { false }
        }
    }

    override suspend fun signIn(
        token: String,
        request: HubSignInRequest,
    ): HubAnswer<SignInProgress?> = guarded {
        val response =
            http.request("https://$address") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                // The hub asks the provider before it answers.
                timeout { requestTimeoutMillis = providerTimeout.inWholeMilliseconds }
                describe(request)
            }
        when (response.status) {
            HttpStatusCode.NoContent,
            HttpStatusCode.BadRequest,
            HttpStatusCode.Forbidden,
            HttpStatusCode.NotFound -> HubAnswer.Ok(null)
            else -> answer(response) { HubJson.decodeFromString<SignInProgress>(it) }
        }
    }

    override suspend fun reset(
        token: String,
        request: HubResetRequest,
    ): HubAnswer<HubResetAnswer> = guarded {
        val response =
            http.request("https://$address") {
                bearerAuth(token)
                contentType(ContentType.Application.Json)
                timeout { requestTimeoutMillis = providerTimeout.inWholeMilliseconds }
                describe(request)
            }
        when (response.status) {
            HttpStatusCode.Conflict -> {
                val refusal = HubJson.decodeFromString<ResetRefusal>(response.bodyAsText())
                HubAnswer.Ok(HubResetAnswer.Refused(refusal.reason))
            }
            HttpStatusCode.BadRequest,
            HttpStatusCode.Forbidden,
            HttpStatusCode.NotFound ->
                HubAnswer.Ok(HubResetAnswer.Refused(ResetRefusalReason.Unknown))
            else ->
                answer(response) {
                    if (request is HubResetRequest.Ask) {
                        HubResetAnswer.Asked(HubJson.decodeFromString(it))
                    } else {
                        HubResetAnswer.Attempt(HubJson.decodeFromString(it))
                    }
                }
        }
    }

    override suspend fun move(
        token: String,
        request: HubMoveRequest,
    ): HubAnswer<HubMoveAnswer> = guarded {
        // A year of history is much to write, and this can be the thread of the screen.
        val content =
            (request as? HubMoveRequest.Prepare)?.let {
                withContext(compute) { HubJson.encodeToString(it.content) }
            }
        val response =
            http.request("https://$address") {
                bearerAuth(token)
                // The history of a year is long, and the hub writes it all at once.
                timeout { requestTimeoutMillis = moveTimeout.inWholeMilliseconds }
                describe(request, content)
            }
        when (response.status) {
            HttpStatusCode.Conflict -> {
                val refusal = HubJson.decodeFromString<MoveRefusal>(response.bodyAsText())
                HubAnswer.Ok(HubMoveAnswer.Refused(refusal))
            }
            HttpStatusCode.NotFound -> HubAnswer.Ok(HubMoveAnswer.NotThere)
            HttpStatusCode.Forbidden -> HubAnswer.NotAHub
            else -> answer(response) { HubMoveAnswer.Is(HubJson.decodeFromString(it)) }
        }
    }

    override suspend fun notices(token: String, after: Long): HubAnswer<LiveNotices> =
        call(
            HttpMethod.Get,
            HubNoticePaths.NOTICES,
            {
                bearerAuth(token)
                parameter(HubNoticePaths.AFTER, after)
            },
        ) {
            HubJson.decodeFromString(it)
        }

    override suspend fun history(
        token: String,
        accountId: String,
        windowId: String,
    ): HubAnswer<LiveHistory> =
        call(
            HttpMethod.Get,
            HubLivePaths.history(accountId),
            {
                bearerAuth(token)
                parameter(HubLivePaths.WINDOW, windowId)
            },
        ) {
            HubJson.decodeFromString(it)
        }

    override suspend fun update(token: String, start: Boolean): HubAnswer<HubUpdate?> = guarded {
        val response =
            http.request("https://$address${HubProtocol.UPDATE_PATH}") {
                method = if (start) HttpMethod.Post else HttpMethod.Get
                bearerAuth(token)
            }
        when (response.status) {
            HttpStatusCode.Accepted,
            HttpStatusCode.Conflict -> HubAnswer.Ok(HubJson.decodeFromString(response.bodyAsText()))
            HttpStatusCode.Forbidden -> HubAnswer.Ok(null)
            else -> answer(response) { HubJson.decodeFromString<HubUpdate>(it) }
        }
    }

    override fun close(): Unit = http.close()

    private suspend fun <T> call(
        method: HttpMethod,
        path: String,
        configure: HttpRequestBuilder.() -> Unit = {},
        read: (String) -> T,
    ): HubAnswer<T> = guarded {
        val response =
            http.request("https://$address$path") {
                this.method = method
                configure()
            }
        answer(response, read)
    }

    private companion object {
        val timeout = 10.seconds
        val providerTimeout = 60.seconds
        val moveTimeout = 120.seconds

        /** Three signs of life did not come. */
        val longestSilence = (HubLivePaths.SECONDS_BETWEEN_SIGNS * 3).seconds
    }
}

/** Runs a call, and says why when no answer came. */
private class Guard {
    @Volatile var sawOtherCertificate = false

    suspend operator fun <T> invoke(work: suspend () -> HubAnswer<T>): HubAnswer<T> {
        sawOtherCertificate = false
        return try {
            work()
        } catch (_: IOException) {
            noAnswer
        } catch (_: CancellationException) {
            // URLSession reports a refused certificate as a cancelled request. That is not the
            // same as a caller that has gone.
            currentCoroutineContext().ensureActive()
            noAnswer
        } catch (_: SerializationException) {
            HubAnswer.NotAHub
        }
    }

    private val noAnswer: HubAnswer<Nothing>
        get() = if (sawOtherCertificate) HubAnswer.OtherCertificate else HubAnswer.Unreachable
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

private fun HttpRequestBuilder.describe(request: HubMoveRequest, content: String?) {
    when (request) {
        is HubMoveRequest.Prepare -> {
            method = HttpMethod.Put
            url.encodedPath = HubMovePaths.move(request.id)
            contentType(ContentType.Application.Json)
            setBody(content.orEmpty())
        }
        is HubMoveRequest.Look -> {
            method = HttpMethod.Get
            url.encodedPath = HubMovePaths.move(request.id)
        }
        is HubMoveRequest.Commit -> {
            method = HttpMethod.Post
            url.encodedPath = HubMovePaths.commit(request.id)
        }
        is HubMoveRequest.Abort -> {
            method = HttpMethod.Post
            url.encodedPath = HubMovePaths.abort(request.id)
        }
    }
}

/** The method, path and body of [request]. */
private fun HttpRequestBuilder.describe(request: HubRequest) {
    when (request) {
        is HubRequest.Refresh -> {
            method = HttpMethod.Post
            url.encodedPath = HubLivePaths.REFRESH
            setBody(HubJson.encodeToString(RefreshRequest(request.accountId)))
        }
        is HubRequest.Rename -> {
            method = HttpMethod.Patch
            url.encodedPath = HubLivePaths.account(request.accountId)
            setBody(HubJson.encodeToString(AccountChange(request.nickname)))
        }
        is HubRequest.Remove -> {
            method = HttpMethod.Delete
            url.encodedPath = HubLivePaths.account(request.accountId)
        }
        is HubRequest.Sort -> {
            method = HttpMethod.Put
            url.encodedPath = HubLivePaths.ORDER
            setBody(HubJson.encodeToString(AccountOrder(request.accountIds)))
        }
        is HubRequest.ConfirmResets -> {
            method = HttpMethod.Post
            url.encodedPath = HubResetPaths.confirm(request.accountId)
        }
        is HubRequest.Settings -> {
            method = HttpMethod.Patch
            url.encodedPath = HubLivePaths.SETTINGS
            setBody(HubJson.encodeToString(request.change))
        }
    }
}

private fun HttpRequestBuilder.describe(request: HubResetRequest) {
    val attempt = HubResetPaths.attempt(request.accountId, request.key)
    when (request) {
        is HubResetRequest.Use -> {
            method = HttpMethod.Put
            url.encodedPath = attempt
            setBody(HubJson.encodeToString(request.content))
        }
        is HubResetRequest.Settle -> {
            method = HttpMethod.Post
            url.encodedPath = "$attempt/${request.action}"
        }
        is HubResetRequest.Ask -> {
            method = HttpMethod.Put
            url.encodedPath = HubResetPaths.ask(request.accountId, request.key)
        }
    }
}

private fun HttpRequestBuilder.describe(request: HubSignInRequest) {
    method = HttpMethod.Post
    when (request) {
        is HubSignInRequest.Start -> {
            url.encodedPath = HubSignInPaths.SIGN_INS
            setBody(HubJson.encodeToString(request.request))
        }
        is HubSignInRequest.Look -> {
            method = HttpMethod.Get
            url.encodedPath = HubSignInPaths.signIn(request.id)
        }
        is HubSignInRequest.Prove -> {
            url.encodedPath = HubSignInPaths.proof(request.id)
            setBody(HubJson.encodeToString(SignInProof(request.text)))
        }
        is HubSignInRequest.Choose -> {
            url.encodedPath = HubSignInPaths.choice(request.id)
            setBody(HubJson.encodeToString(request.choice))
        }
        is HubSignInRequest.End -> {
            method = HttpMethod.Delete
            url.encodedPath = HubSignInPaths.signIn(request.id)
        }
    }
}

/** The data of each server-sent event. An event that is cut off does not count. */
internal fun ByteReadChannel.events(): Flow<String> = flow {
    val data = mutableListOf<String>()
    while (true) {
        val line = readLine() ?: break
        if (line.startsWith(DATA)) {
            data += line.removePrefix(DATA).removePrefix(" ")
        } else if (line.isEmpty() && data.isNotEmpty()) {
            emit(data.joinToString("\n"))
            data.clear()
        }
    }
}

private const val DATA = "data:"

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

/**
 * A client that accepts what the system trusts for the name of the server. It follows no redirects
 * and keeps no cookies, because the service token must go to one server only.
 */
internal expect fun publicHttpClient(configure: HttpClientConfig<*>.() -> Unit): HttpClient
