package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubDevice
import dev.sebastiano.headroom.hub.protocol.HubDevicePaths
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.NumberRequest
import dev.sebastiano.headroom.hub.protocol.PairAnswer
import dev.sebastiano.headroom.hub.protocol.PairRefused
import dev.sebastiano.headroom.hub.protocol.PairRequest
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.serialization.SerializationException

/** What the apps call. It uses no cookies, so a browser cannot do anything here for its user. */
internal class DeviceApi(private val pairing: Pairing, private val outside: HubOutside) {
    fun install(route: Route) {
        with(route) {
            post(HubDevicePaths.PAIR) { call.pair() }
            get(HubDevicePaths.DEVICE) {
                call.withDevice {
                    val isPaired = it.number == null
                    val way = if (isPaired) outside.access else null
                    call.json(HubDevice(it.name, isPaired, it.readOnly, way))
                }
            }
            post(HubDevicePaths.NUMBER) { call.confirm() }
            delete(HubDevicePaths.DEVICE) {
                call.withDevice {
                    pairing.remove(it.id)
                    call.respond(HttpStatusCode.NoContent)
                }
            }
        }
    }

    private suspend fun ApplicationCall.pair() {
        val request = receiveJson<PairRequest>() ?: return respond(HttpStatusCode.BadRequest)
        when (val result = pairing.pair(request)) {
            is PairResult.Done -> {
                val seconds = Pairing.lifetime.inWholeSeconds.toInt()
                json(PairAnswer(result.token, result.deviceName, seconds))
            }
            is PairResult.Refused -> json(PairRefused(result.reason), HttpStatusCode.Forbidden)
        }
    }

    private suspend fun ApplicationCall.confirm() {
        val request = receiveJson<NumberRequest>() ?: return respond(HttpStatusCode.BadRequest)
        val answer = token()?.let { pairing.confirm(it, request.number) }
        if (answer == null) respond(HttpStatusCode.Unauthorized) else json(answer)
    }

    private suspend fun ApplicationCall.withDevice(answer: suspend (DeviceEntity) -> Unit) {
        val device = token()?.let { pairing.known.signedIn(it) }
        if (device == null) respond(HttpStatusCode.Unauthorized) else answer(device)
    }
}

internal suspend inline fun <reified T> ApplicationCall.json(
    value: T,
    status: HttpStatusCode = HttpStatusCode.OK,
) {
    response.header(HttpHeaders.CacheControl, "no-store")
    respondText(HubJson.encodeToString(value), ContentType.Application.Json, status)
}

/** Null when the body is too long or is something else. */
internal suspend inline fun <reified T> ApplicationCall.receiveJson(
    maxBytes: Long = MAX_REQUEST_BYTES,
): T? =
    try {
        receiveUpTo(maxBytes)?.let { HubJson.decodeFromString<T>(it.decodeToString()) }
    } catch (_: SerializationException) {
        null
    }

internal fun ApplicationCall.token(): String? =
    request.header(HttpHeaders.Authorization)?.removePrefix("Bearer ")

internal const val MAX_REQUEST_BYTES = 4_096L
