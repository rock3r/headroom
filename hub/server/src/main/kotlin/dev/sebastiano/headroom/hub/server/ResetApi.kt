package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubResetPaths
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.ResetRefusal
import dev.sebastiano.headroom.hub.protocol.UseReset
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.post
import io.ktor.server.routing.put

/** Lets a paired device use a reset, and settle an attempt that is not clear. */
internal class ResetApi(private val devices: KnownDevices, private val resets: HubResets) {
    fun install(route: Route) {
        with(route) {
            put(HubResetPaths.attempt("{id}", "{key}")) {
                call.withAttempt { accountId, key ->
                    val request = receiveJson<UseReset>()
                    if (request == null || !KEY.matches(key)) respond(HttpStatusCode.BadRequest)
                    else reply(resets.use(accountId, key, request))
                }
            }
            val actions =
                mapOf(
                    HubResetPaths.check("{id}", "{key}") to LiveAttemptAction.CHECK,
                    HubResetPaths.retry("{id}", "{key}") to LiveAttemptAction.RETRY,
                    HubResetPaths.close("{id}", "{key}") to LiveAttemptAction.CLOSE,
                )
            actions.forEach { (path, action) ->
                post(path) {
                    call.withAttempt { id, key -> reply(resets.settle(id, key, action)) }
                }
            }
        }
    }

    private suspend fun ApplicationCall.withAttempt(
        answer: suspend ApplicationCall.(accountId: String, key: String) -> Unit,
    ) =
        pairedDevice(devices, LiveCapability.USE_RESET) {
            answer(parameters["id"].orEmpty(), parameters["key"].orEmpty())
        }

    private suspend fun ApplicationCall.reply(reply: ResetReply) {
        when (reply) {
            is ResetReply.Attempt -> json(reply.attempt.toMessage())
            is ResetReply.Refused -> json(ResetRefusal(reply.reason), HttpStatusCode.Conflict)
            ResetReply.Unknown -> respond(HttpStatusCode.NotFound)
        }
    }

    private companion object {
        /** The hub sends the key to the provider too. */
        val KEY = Regex("[0-9A-Za-z-]{16,64}")
    }
}
