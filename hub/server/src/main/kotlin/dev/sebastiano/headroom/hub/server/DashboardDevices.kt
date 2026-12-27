package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.PairingLink
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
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
            get(APPROVE) { signedIn { call.showApproval(call.id()) } }
            get("$APPROVE/state") { signedIn { call.state(stateOf(call.id())) } }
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
            post(APPROVE) { signedInForm { call.approve(it["id"].orEmpty()) } }
            listOf(REFUSE, REMOVE).forEach { path ->
                post(path) {
                    signedInForm {
                        pairing.remove(it["id"].orEmpty())
                        call.goTo()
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
            is Invitation.Used -> goTo("$APPROVE?id=${now.device.id}")
            Invitation.Expired,
            Invitation.Gone -> page { invitationOverPage(now) }
            Invitation.None -> goTo()
        }
    }

    private suspend fun ApplicationCall.showApproval(id: String) {
        val device = pairing.device(id)
        val number = device?.number
        when {
            device == null -> page { invitationOverPage(Invitation.Gone) }
            number == null -> goTo("/?added=${device.id}")
            else -> page { approvalPage(device, number) }
        }
    }

    private suspend fun stateOf(id: String): String {
        val device = pairing.device(id)
        return if (device == null) "gone" else if (device.number == null) "approved" else WAITING
    }

    private suspend fun ApplicationCall.state(text: String) {
        response.header(HttpHeaders.CacheControl, "no-store")
        respondText(text)
    }

    private fun ApplicationCall.id(): String = request.queryParameters["id"].orEmpty()

    private suspend fun ApplicationCall.approve(id: String) {
        val device = pairing.approve(id)
        if (device != null) return goTo("/?added=${device.id}")
        refuse(
            "This device is not waiting any more",
            "Headroom stopped waiting, or more than ${Pairing.lifetime.inWholeMinutes} minutes " +
                "have passed. Add the device again.",
            HttpStatusCode.Conflict,
        )
    }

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
        const val APPROVE = "/approve-device"
        const val REFUSE = "/refuse-device"

        /** What a page says while the device waits. */
        const val WAITING = "waiting"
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
