package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubMovePaths
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.put

/** Lets a paired device give its accounts to the hub. */
internal class MoveApi(private val devices: KnownDevices, private val moves: HubMoves) {
    fun install(route: Route) {
        with(route) {
            put(HubMovePaths.move("{id}")) {
                call.withMove { device, id ->
                    val request = receiveJson<MoveRequest>(MAX_MOVE_BYTES)
                    if (request == null) respond(HttpStatusCode.BadRequest)
                    else reply(moves.prepare(device, id, request))
                }
            }
            get(HubMovePaths.move("{id}")) {
                call.withMove { device, id -> reply(moves.find(device, id)) }
            }
            post(HubMovePaths.commit("{id}")) {
                call.withMove { device, id -> reply(moves.commit(device, id)) }
            }
            post(HubMovePaths.abort("{id}")) {
                call.withMove { device, id -> reply(moves.abort(device, id)) }
            }
        }
    }

    private suspend fun ApplicationCall.withMove(
        answer: suspend ApplicationCall.(deviceId: String, id: String) -> Unit,
    ) =
        pairedDevice(devices, LiveCapability.MOVE_ACCOUNTS) { device ->
            val id = parameters["id"].orEmpty()
            if (ID.matches(id)) answer(device.id, id) else respond(HttpStatusCode.BadRequest)
        }

    private suspend fun ApplicationCall.reply(reply: MoveReply) {
        when (reply) {
            is MoveReply.Answer -> json(reply.answer)
            is MoveReply.Refused -> json(reply.refusal, HttpStatusCode.Conflict)
            MoveReply.Unknown -> respond(HttpStatusCode.NotFound)
        }
    }

    private companion object {
        val ID = Regex("[0-9A-Za-z-]{16,64}")

        /** A year of history of many accounts. */
        const val MAX_MOVE_BYTES = 64L * 1024 * 1024
    }
}
