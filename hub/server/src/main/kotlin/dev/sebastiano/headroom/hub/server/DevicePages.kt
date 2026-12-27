package dev.sebastiano.headroom.hub.server

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.InputType
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.h3
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.li
import kotlinx.html.noScript
import kotlinx.html.ol
import kotlinx.html.p
import kotlinx.html.role
import kotlinx.html.section
import kotlinx.html.span
import kotlinx.html.ul

/** The devices on the hub's first page. */
internal fun FlowContent.devicesSection(devices: List<DeviceEntity>) = section {
    div("heading") {
        h2 { +"Devices" }
        if (devices.isNotEmpty()) addDeviceForm("Add device", "secondary")
    }
    if (devices.isEmpty()) {
        div("empty") {
            h3 { +"No devices yet" }
            p { +"Connect Headroom on your Mac to this hub." }
            addDeviceForm("Add device", "primary")
        }
    } else {
        ul("devices") { devices.forEach { li { device(it) } } }
    }
}

private fun FlowContent.device(device: DeviceEntity) {
    val number = device.number
    div {
        h3 { +device.name }
        p("hint") {
            +if (number != null) "Waiting for you to approve it" else "Added on ${device.day}"
        }
    }
    if (number != null) {
        a(href = "${DashboardDevices.APPROVE}?id=${device.id}", classes = "button primary") {
            +"Continue"
        }
    } else {
        a(href = "${DashboardDevices.REMOVE}?id=${device.id}", classes = "button secondary") {
            +"Remove"
            span("unseen") { +" ${device.name}" }
        }
    }
}

private fun FlowContent.addDeviceForm(text: String, look: String) =
    form(action = DashboardDevices.ADD, method = FormMethod.post) {
        button(type = ButtonType.submit, classes = look) { +text }
    }

/** @param warnAbout the host that this browser uses, when an app on a Mac cannot use it. */
internal fun HTML.linkPage(open: Invitation.Open, link: String, warnAbout: String?) =
    page("Add a device", signedIn = true) {
        h1 { +"Add a device" }
        if (warnAbout != null) {
            div("notice calm") {
                +"Headroom on a Mac cannot use the address $warnAbout. If it does not find the "
                +"hub, open this dashboard with the hub's IP address, and add the device there."
            }
        }
        div("ways") {
            section {
                h2 { +"This Mac" }
                p { +"Headroom opens and asks if you want to connect." }
                a(href = link, classes = "button primary") { +"Open in Headroom" }
                p("hint") {
                    +"If nothing opens, "
                    a(href = RELEASES, target = "_blank") { +"install Headroom" }
                    +" on this Mac first."
                }
            }
            section {
                h2 { +"Another Mac" }
                p { +"In Headroom on that Mac, open Settings, then Hub. Paste this link there." }
                div {
                    label {
                        htmlFor = "link"
                        +"Pairing link"
                    }
                    div("box") {
                        input(type = InputType.text) {
                            id = "link"
                            readonly = true
                            attributes["spellcheck"] = "false"
                            value = link
                        }
                    }
                }
            }
        }
        div("status") {
            watch("${DashboardDevices.ADD}/state", open.key, "Waiting for Headroom")
            p("hint") {
                +"The link works once, for "
                span {
                    attributes["data-left"] = open.left.inWholeSeconds.toString()
                    +minutesText(open.left.inWholeSeconds)
                }
                +". Do not send it to other people."
            }
            postButton("${DashboardDevices.ADD}/cancel", "Cancel", "secondary")
        }
    }

internal fun HTML.approvalPage(device: DeviceEntity, number: String) =
    page("Approve ${device.name}", signedIn = true, narrow = true) {
        h1 { +"Approve this device?" }
        // Not in the heading: a name can be long.
        p("name") { +device.name }
        ol("steps numbered") {
            li {
                h2 { +"Type this number into Headroom" }
                p("number") {
                    // Read digit by digit, as the user types it.
                    attributes["aria-label"] = number.toList().joinToString(" ")
                    role = "text"
                    number.chunked(NUMBER_GROUP).forEach { span { +it } }
                }
            }
            li {
                h2 { +"Approve when Headroom says so" }
                div("buttons") {
                    postButton(DashboardDevices.APPROVE, "Approve", "primary", device.id)
                    postButton(DashboardDevices.REFUSE, "Refuse", "secondary", device.id)
                }
            }
        }
        p("hint") {
            +"If your own Headroom does not ask for a number, somebody else has used the link. "
            +"Then select Refuse."
        }
        watch("${DashboardDevices.APPROVE}/state?id=${device.id}", DashboardDevices.WAITING)
    }

internal fun HTML.invitationOverPage(state: Invitation) {
    val isExpired = state == Invitation.Expired
    val heading = if (isExpired) "This link does not work any more" else "The device was not added"
    page(heading, signedIn = true, narrow = true) {
        h1 { +heading }
        p {
            if (isExpired) {
                +"Nobody used it in time, or you cancelled it."
            } else {
                +"Headroom stopped waiting, somebody refused the device, or nobody approved it "
                +"within ${Pairing.lifetime.inWholeMinutes} minutes."
            }
        }
        div("buttons") {
            addDeviceForm("Make a new link", "primary")
            a(href = "/", classes = "button secondary") { +"Back" }
        }
    }
}

internal fun HTML.removePage(device: DeviceEntity) =
    page("Remove ${device.name}", signedIn = true, narrow = true) {
        h1 { +"Remove ${device.name}?" }
        p { +"It cannot use this hub any more. To use it again, you must add it again." }
        div("buttons") {
            postButton(DashboardDevices.REMOVE, "Remove", "danger", device.id)
            a(href = "/", classes = "button secondary") { +"Cancel" }
        }
    }

private fun FlowContent.postButton(
    path: String,
    text: String,
    look: String,
    deviceId: String? = null,
) =
    form(action = path, method = FormMethod.post) {
        deviceId?.let { input(type = InputType.hidden, name = "id") { value = it } }
        button(type = ButtonType.submit, classes = look) { +text }
    }

/** The script asks [path] for its state, and loads the page again when it is not [state]. */
private fun FlowContent.watch(path: String, state: String, text: String? = null) {
    p(if (text != null) "waiting" else null) {
        attributes["data-watch"] = path
        attributes["data-state"] = state
        text?.let { +it }
    }
    noScript { p("hint") { a(href = "") { +"Load this page again to see what has changed" } } }
}

private fun minutesText(seconds: Long): String {
    val minutes = (seconds + SECONDS - 1) / SECONDS
    return if (minutes == 1L) "1 minute" else "$minutes minutes"
}

private val DeviceEntity.day: String
    get() = Instant.ofEpochMilli(addedAt).atZone(ZoneId.systemDefault()).format(dayFormat)

private val dayFormat = DateTimeFormatter.ofPattern("d MMMM uuuu", Locale.ENGLISH)
private const val RELEASES = "https://github.com/rock3r/headroom/releases/latest"
private const val NUMBER_GROUP = 3
private const val SECONDS = 60
