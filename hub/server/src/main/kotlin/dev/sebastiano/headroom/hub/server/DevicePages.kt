package dev.sebastiano.headroom.hub.server

import kotlin.time.Duration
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
import kotlinx.html.input
import kotlinx.html.li
import kotlinx.html.noScript
import kotlinx.html.p
import kotlinx.html.progress
import kotlinx.html.role
import kotlinx.html.section
import kotlinx.html.span
import kotlinx.html.ul

/** @param isNext whether a first device is what the user needs now. */
internal fun FlowContent.devicesSection(list: DeviceList, isNext: Boolean) = section {
    if (list.all.isEmpty() && list.open == null) {
        h2 { +"Devices" }
        p { +"Connect a Mac or an Android phone, and Headroom there can use this hub." }
        addDeviceForm("Add device", if (isNext) "primary" else "secondary")
    } else {
        div("heading") {
            h2 { +"Devices" }
            if (list.open == null) addDeviceForm("Add device", "secondary")
        }
        ul("devices") {
            list.open?.let { li { invitation(it) } }
            list.all.forEach { li { device(it, list.age(it.seenAt)) } }
        }
    }
}

private fun FlowContent.invitation(open: Invitation.Open) {
    div {
        h3 { +"Waiting for a device" }
        p("hint") {
            +"The link works for "
            minutes(open.left)
        }
    }
    a(href = DashboardDevices.ADD, classes = "button primary") { +"Continue" }
}

private fun FlowContent.device(device: DeviceEntity, age: Duration) {
    val number = device.number
    div {
        h3 { +device.name }
        p("hint") {
            if (number != null) {
                +"Waiting for its number"
            } else {
                if (device.readOnly) +"Read-only. "
                +"Last seen "
                span {
                    attributes["data-seen"] = device.id
                    +agoText(age.inWholeSeconds)
                }
            }
        }
    }
    if (number != null) {
        a(href = "${DashboardDevices.NUMBER}?id=${device.id}", classes = "button primary") {
            +"Continue"
        }
    } else {
        div("actions") {
            action(DashboardDevices.ACCESS, "Access", device)
            action(DashboardDevices.REMOVE, "Remove", device)
        }
    }
}

private fun FlowContent.action(path: String, text: String, device: DeviceEntity) =
    a(href = "$path?id=${device.id}", classes = "button quiet") {
        +text
        span("unseen") { +" ${device.name}" }
    }

private fun FlowContent.addDeviceForm(text: String, look: String) =
    form(action = DashboardDevices.ADD, method = FormMethod.post) {
        button(type = ButtonType.submit, classes = look) { +text }
    }

/** @param warnAbout the host that this browser uses, when an app cannot use it. */
internal fun HTML.linkPage(open: Invitation.Open, link: String, warnAbout: String?) =
    page("Add a device", signedIn = true) {
        h1 { +"Add a device" }
        if (warnAbout != null) {
            div("notice calm") {
                +"Headroom cannot use the address $warnAbout. If it does not find the "
                +"hub, open this dashboard with the hub's IP address, and add the device there."
            }
        }
        div("ways") {
            section {
                h2 { +"This device" }
                p { +"Headroom opens and asks if you want to connect." }
                a(href = link, classes = "button primary") { +"Open in Headroom" }
                p("hint") {
                    +"If nothing opens, "
                    a(href = RELEASES, target = "_blank") { +"install Headroom" }
                    +" on it first."
                }
            }
            section {
                h2 { +"An Android phone" }
                p { +"In Headroom on the phone, open Settings, then Headroom Hub. Scan this code." }
                qrCode(link, "QR code with the pairing link")
            }
            section {
                h2 { +"Another Mac" }
                p { +"In Headroom on that Mac, open Settings, then Hub. Paste this link there." }
                copyField("link", "Pairing link", link)
            }
        }
        div("status") {
            watch("${DashboardDevices.ADD}/state", open.key, "Waiting for Headroom")
            p("hint") {
                +"The link and the code are the same, and work once. You have "
                minutes(open.left)
                +". Do not send it to other people."
            }
            timeBar(open.left)
            postButton("${DashboardDevices.ADD}/cancel", "Cancel", "secondary")
        }
    }

internal fun HTML.numberPage(device: DeviceEntity, number: String, left: Duration) {
    val triesLeft = Pairing.MAX_TRIES - device.wrongNumbers
    val isWrong = device.wrongNumbers > 0
    page("Connect ${device.name}", signedIn = true, narrow = true, hasProblem = isWrong) {
        h1 { +"Connect this device?" }
        // Not in the heading: a name can be long.
        p("name") { +device.name }
        if (device.readOnly) p { +"It can see your limits, but it cannot change anything." }
        p("task") { +"To connect it, type this number into Headroom." }
        p("number") {
            // Read digit by digit, as the user types it.
            attributes["aria-label"] = number.toList().joinToString(" ")
            role = "text"
            number.chunked(NUMBER_GROUP).forEach { span { +it } }
        }
        if (isWrong) {
            p("problem") {
                role = "alert"
                +"Headroom sent a wrong number. "
                +if (triesLeft == 1) "You can try one more time." else "Look again."
            }
        }
        div("status") {
            watch(
                "${DashboardDevices.NUMBER}/state?id=${device.id}",
                device.numberKey,
                "Waiting for the number",
            )
            p("hint") {
                +"You have "
                minutes(left)
                +"."
            }
            timeBar(left)
            postButton(DashboardDevices.REFUSE, "Refuse", "secondary", device.id)
        }
        p("hint") {
            +"If your own Headroom does not ask for a number, somebody else has used the link. "
            +"Then select Refuse, and give the number to nobody."
        }
    }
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
                +"Headroom stopped waiting, somebody refused the device, or the right "
                +"number did not come within ${Pairing.lifetime.inWholeMinutes} minutes and three "
                +"tries."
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

internal fun FlowContent.postButton(
    path: String,
    text: String,
    look: String,
    id: String? = null,
) = postButton(path, text, look, id?.let { mapOf("id" to it) }.orEmpty())

/** @param values what the form sends. */
internal fun FlowContent.postButton(
    path: String,
    text: String,
    look: String,
    values: Map<String, String>,
) =
    form(action = path, method = FormMethod.post) {
        values.forEach { (name, sent) ->
            input(type = InputType.hidden, name = name) { value = sent }
        }
        button(type = ButtonType.submit, classes = look) { +text }
    }

/** The script asks [path] for its state, and loads the page again when it is not [state]. */
internal fun FlowContent.watch(path: String, state: String, text: String) {
    p("waiting") {
        attributes["data-watch"] = path
        attributes["data-state"] = state
        +text
    }
    noScript { p("hint") { a(href = "") { +"Load this page again to see what has changed" } } }
}

/** The script counts this down. */
internal fun FlowContent.minutes(left: Duration) = span {
    attributes["data-left"] = left.inWholeSeconds.toString()
    val minutes = (left.inWholeSeconds + SECONDS - 1) / SECONDS
    +if (minutes == 1L) "1 minute" else "$minutes minutes"
}

/** The same bar as for a quota. The text beside it says the same. */
internal fun FlowContent.timeBar(left: Duration) = progress {
    max = Pairing.lifetime.inWholeSeconds.toString()
    value = left.inWholeSeconds.toString()
    attributes["aria-hidden"] = "true"
}

/** The same words as in `dashboard.js`. */
internal fun agoText(seconds: Long): String {
    val units = listOf("day" to DAY, "hour" to HOUR, "minute" to SECONDS)
    val (unit, size) = units.find { seconds >= it.second } ?: return "just now"
    val count = seconds / size
    return if (count == 1L) "1 $unit ago" else "$count ${unit}s ago"
}

internal const val RELEASES = "https://github.com/rock3r/headroom/releases/latest"
private const val NUMBER_GROUP = 3
private const val SECONDS = 60
private const val HOUR = 3_600
private const val DAY = 86_400
