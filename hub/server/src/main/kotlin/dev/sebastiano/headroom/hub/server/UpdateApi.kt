package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubProtocol
import io.ktor.http.HttpStatusCode
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/** Lets a paired device update the hub. This API never changes; see [HubProtocol]. */
internal class UpdateApi(private val devices: KnownDevices, private val updates: HubUpdates) {
    fun install(route: Route) {
        with(route) {
            get(HubProtocol.UPDATE_PATH) {
                call.pairedDevice(devices, capability = null) {
                    call.json(updates.status.value.forApps)
                }
            }
            post(HubProtocol.UPDATE_PATH) {
                call.pairedDevice(devices, capability = null) { device ->
                    when {
                        device.readOnly || !updates.canUpdate ->
                            call.respond(HttpStatusCode.Forbidden)
                        updates.begin() ->
                            call.json(updates.status.value.forApps, HttpStatusCode.Accepted)
                        else -> call.json(updates.status.value.forApps, HttpStatusCode.Conflict)
                    }
                }
            }
        }
    }
}
