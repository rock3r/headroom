package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.PairingLink
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.routing.Route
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
            get(ADD) { guard.signedIn(call) { call.showInvitation() } }
            // The page asks this again and again, and loads itself again when the answer changes.
            get("$ADD/state") { guard.signedIn(call) { call.state(pairing.invitation().key) } }
            get(NUMBER) { guard.signedIn(call) { call.showNumber(call.id()) } }
            get("$NUMBER/state") {
                guard.signedIn(call) { call.state(pairing.known.device(call.id()).numberKey) }
            }
            get(REMOVE) {
                guard.signedIn(call) {
                    val device = pairing.known.device(call.id())?.takeIf { it.number == null }
                    if (device == null) call.goTo() else call.page { removePage(device) }
                }
            }
            get(ACCESS) {
                guard.signedIn(call) {
                    val device = pairing.known.device(call.id())?.takeIf { it.number == null }
                    if (device == null) call.goTo() else call.page { accessPage(device) }
                }
            }
            post(ACCESS) { guard.signedInForm(call) { call.changeAccess(it) } }
            listOf("$ADD/cancel", REFUSE).forEach {
                get(it) { guard.signedIn(call) { call.goTo() } }
            }
            post(ADD) {
                guard.signedInForm(call) {
                    pairing.invite()
                    call.goTo(ADD)
                }
            }
            post("$ADD/cancel") {
                guard.signedInForm(call) {
                    pairing.cancelInvitation()
                    call.goTo()
                }
            }
            listOf(REFUSE to HomeNotice.Refused, REMOVE to HomeNotice.Removed).forEach {
                (path, notice) ->
                post(path) {
                    guard.signedInForm(call) {
                        pairing.remove(it["id"].orEmpty())
                        call.goTo("/?${notice.key}")
                    }
                }
            }
        }
    }

    private suspend fun ApplicationCall.changeAccess(form: Parameters) {
        val device = pairing.known.device(form["id"].orEmpty())
        val readOnly = form[READ_ONLY]?.toBooleanStrictOrNull()
        if (device == null || readOnly == null) return goTo()
        pairing.setReadOnly(device.id, readOnly)
        goTo("/?${(if (readOnly) HomeNotice.ReadOnly else HomeNotice.NotReadOnly).key}")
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
        val device = pairing.known.device(id)
        val number = device?.number
        when {
            device == null -> page { invitationOverPage(Invitation.Gone) }
            number == null -> goTo("/?added=${device.id}")
            else -> {
                val left = Pairing.lifetime - pairing.known.age(device.addedAt)
                page { numberPage(device, number, left) }
            }
        }
    }

    suspend fun list(): DeviceList =
        DeviceList(pairing.devices(), pairing.invitation() as? Invitation.Open, pairing.known::age)

    private fun ApplicationCall.id(): String = request.queryParameters["id"].orEmpty()

    /** The address that this browser uses comes first, because it works at least here. */
    private fun ApplicationCall.linkAddresses(): List<HubAddress> =
        (listOf(host()) + addresses())
            .distinct()
            .filter(HubAddress::isSupported)
            .ifEmpty { listOf("localhost") }
            .take(MAX_ADDRESSES)
            .map { HubAddress(it, port()) }

    companion object {
        const val ADD = "/add-device"
        const val REMOVE = "/remove-device"
        const val NUMBER = "/connect-device"
        const val REFUSE = "/refuse-device"
        const val ACCESS = "/device-access"
        const val READ_ONLY = "read-only"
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
        it.id + (if (it.number == null) "" else "?") + if (it.readOnly) "-" else ""
    }
