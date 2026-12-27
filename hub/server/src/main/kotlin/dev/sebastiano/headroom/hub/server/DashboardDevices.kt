package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.PairingLink
import io.ktor.http.HttpHeaders
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.RoutingContext
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/**
 * The part of the dashboard that adds and removes devices.
 *
 * @param addresses more names and addresses of the hub, in the order in which an app tries them.
 */
internal class DashboardDevices(
    private val about: HubAbout,
    private val guard: DashboardGuard,
    private val pairing: Pairing,
    private val addresses: () -> List<String>,
) {
    fun install(route: Route) {
        with(route) {
            get(ADD) { signedIn { call.showInvitation() } }
            // The page asks this again and again, and loads itself again when the answer changes.
            get("$ADD/state") { signedIn { call.state(pairing.invitation().key) } }
            get(NUMBER) { signedIn { call.showNumber(call.id()) } }
            get("$NUMBER/state") { signedIn { call.state(pairing.device(call.id()).numberKey) } }
            get("$LIST/state") { signedIn { call.state(listState()) } }
            get(REMOVE) {
                signedIn {
                    val device = pairing.device(call.id())?.takeIf { it.number == null }
                    if (device == null) call.goTo() else call.page { removePage(device) }
                }
            }
            listOf("$ADD/cancel", REFUSE).forEach { get(it) { signedIn { call.goTo() } } }
            post(ADD) {
                signedInForm {
                    pairing.invite()
                    call.goTo(ADD)
                }
            }
            post("$ADD/cancel") {
                signedInForm {
                    pairing.cancelInvitation()
                    call.goTo()
                }
            }
            listOf(REFUSE to HomeNotice.Refused, REMOVE to HomeNotice.Removed).forEach {
                (path, notice) ->
                post(path) {
                    signedInForm {
                        pairing.remove(it["id"].orEmpty())
                        call.goTo("/?${notice.key}")
                    }
                }
            }
        }
    }

    private suspend fun ApplicationCall.showInvitation() {
        when (val now = pairing.invitation()) {
            is Invitation.Open -> {
                val isUsable = HubAddress.isSupported(host())
                val link =
                    PairingLink(about.hubId, linkAddresses(), now.code, about.plainFingerprint)
                page { linkPage(now, link.text, warnAbout = host().takeUnless { isUsable }) }
            }
            is Invitation.Used -> goTo("$NUMBER?id=${now.device.id}")
            Invitation.Expired,
            Invitation.Gone -> page { invitationOverPage(now) }
            Invitation.None -> goTo()
        }
    }

    private suspend fun ApplicationCall.showNumber(id: String) {
        val device = pairing.device(id)
        val number = device?.number
        when {
            device == null -> page { invitationOverPage(Invitation.Gone) }
            number == null -> goTo("/?added=${device.id}")
            else -> {
                val left = Pairing.lifetime - pairing.age(device.addedAt)
                page { numberPage(device, number, left) }
            }
        }
    }

    /** The key of the list, and then how many seconds ago the hub heard from each device. */
    private suspend fun listState(): String {
        val devices = pairing.devices()
        val isWaiting = pairing.invitation() is Invitation.Open
        val ages = devices.map { "${it.id} ${pairing.age(it.seenAt).inWholeSeconds}" }
        return (listOf(devices.listKey(isWaiting)) + ages).joinToString("\n")
    }

    private suspend fun ApplicationCall.state(text: String) {
        response.header(HttpHeaders.CacheControl, "no-store")
        respondText(text)
    }

    private fun ApplicationCall.id(): String = request.queryParameters["id"].orEmpty()

    /** The address that this browser uses comes first, because it works at least here. */
    private fun ApplicationCall.linkAddresses(): List<HubAddress> =
        (listOf(host()) + addresses())
            .distinct()
            .filter(HubAddress::isSupported)
            .ifEmpty { listOf("localhost") }
            .take(MAX_ADDRESSES)
            .map { HubAddress(it, port()) }

    private suspend fun RoutingContext.signedIn(
        answer: suspend () -> Unit,
    ) = guard.checked(call) { if (guard.isSignedIn(call)) answer() else call.goTo() }

    private suspend fun RoutingContext.signedInForm(
        answer: suspend (Parameters) -> Unit,
    ) = guard.checkedForm(call) { if (guard.isSignedIn(call)) answer(it) else call.goTo() }

    companion object {
        const val ADD = "/add-device"
        const val REMOVE = "/remove-device"
        const val NUMBER = "/connect-device"
        const val REFUSE = "/refuse-device"
        const val LIST = "/devices"
        private const val MAX_ADDRESSES = 5
    }
}

/** Changes exactly when the page about the invitation must change. */
internal val Invitation.key: String
    get() =
        when (this) {
            Invitation.None -> "none"
            is Invitation.Open -> "open"
            is Invitation.Used -> "used"
            Invitation.Expired -> "expired"
            Invitation.Gone -> "gone"
        }

/** Changes exactly when the page with the number must change. */
internal val DeviceEntity?.numberKey: String
    get() = if (this == null) "gone" else if (number == null) "paired" else "waiting $wrongNumbers"

/**
 * Changes exactly when the list of devices must change.
 *
 * @param isWaiting true while a link waits for a device.
 */
internal fun List<DeviceEntity>.listKey(isWaiting: Boolean): String =
    joinToString(",", prefix = if (isWaiting) "waiting " else "devices ") {
        it.id + if (it.number == null) "" else "?"
    }
