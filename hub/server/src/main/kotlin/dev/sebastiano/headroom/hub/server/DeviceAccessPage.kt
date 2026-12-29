package dev.sebastiano.headroom.hub.server

import kotlinx.html.HTML
import kotlinx.html.a
import kotlinx.html.div
import kotlinx.html.h1
import kotlinx.html.p

/** Asks the user before a device may do less or more than now. */
internal fun HTML.accessPage(device: DeviceEntity) {
    val question =
        if (device.readOnly) "Let ${device.name} make changes?"
        else "Make ${device.name} read-only?"
    page("Access of ${device.name}", signedIn = true, narrow = true) {
        h1 { +question }
        p {
            if (device.readOnly) {
                +"It can then use resets, change settings, and add, move and remove accounts. "
                +"Allow this only for a device that is safe with you."
            } else {
                +"It can still show your limits and history. It cannot use resets, change "
                +"settings, or add, move and remove accounts."
            }
        }
        div("buttons") {
            postButton(
                DashboardDevices.ACCESS,
                if (device.readOnly) "Allow changes" else "Make read-only",
                "primary",
                mapOf("id" to device.id, DashboardDevices.READ_ONLY to "${!device.readOnly}"),
            )
            a(href = "/", classes = "button secondary") { +"Cancel" }
        }
    }
}
