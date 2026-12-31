package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubDevicePaths
import dev.sebastiano.headroom.hub.protocol.HubProtocol
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import java.io.IOException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpResponse.BodyHandlers
import java.time.Duration
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runInterruptible

/** What the hub found when it called itself through the internet. */
internal enum class OutsideResult {
    Works,
    /** The name does not exist, or nothing answers there. */
    NoAnswer,
    /** The hub answers to everybody, so nothing protects it. */
    Open,
    TokenRefused,
    /** Cloudflare answers, but it does not reach the hub. */
    TunnelDown,
    /** Something answers that is not this hub. */
    NotThisHub,
}

internal fun interface OutsideCheck {
    suspend fun check(access: OutsideAccess, hubId: String): OutsideResult
}

/** Calls the hub at its public name, first without the token and then with it. */
internal class WebOutsideCheck(
    private val scheme: String = "https",
    private val io: CoroutineDispatcher = Dispatchers.IO,
) : OutsideCheck {
    override suspend fun check(access: OutsideAccess, hubId: String): OutsideResult =
        try {
            runInterruptible(io) { look(access, hubId) }
        } catch (_: IOException) {
            OutsideResult.NoAnswer
        }

    private fun look(access: OutsideAccess, hubId: String): OutsideResult {
        // It follows no redirects, because the token must go to this server only.
        val http = HttpClient.newBuilder().connectTimeout(TIMEOUT).build()
        return http.use {
            val isOpen =
                listOf(HubProtocol.HELLO_PATH, HubDevicePaths.DEVICE).any { path ->
                    it.answer(access.host, path).isFrom(hubId)
                }
            if (isOpen) return OutsideResult.Open
            val answer = it.answer(access.host, HubProtocol.HELLO_PATH, access)
            when {
                answer.isFrom(hubId) -> OutsideResult.Works
                answer.statusCode() in refusals -> OutsideResult.TokenRefused
                answer.statusCode() >= SERVER_ERROR -> OutsideResult.TunnelDown
                else -> OutsideResult.NotThisHub
            }
        }
    }

    private fun HttpClient.answer(
        host: String,
        path: String,
        token: OutsideAccess? = null,
    ): HttpResponse<*> {
        val request = HttpRequest.newBuilder(URI("$scheme://$host$path")).timeout(TIMEOUT)
        if (token != null) {
            request.header(OutsideAccess.ID_HEADER, token.clientId)
            request.header(OutsideAccess.SECRET_HEADER, token.clientSecret)
        }
        return send(request.build(), BodyHandlers.discarding())
    }

    private fun HttpResponse<*>.isFrom(hubId: String): Boolean =
        headers().firstValue(HubProtocol.HUB_HEADER).orElse(null) == hubId

    private companion object {
        val TIMEOUT: Duration = Duration.ofSeconds(10)

        /** Access leads to its sign-in page, unless the policy says to refuse at once. */
        val refusals = setOf(302, 401, 403)
        const val SERVER_ERROR = 500
    }
}
