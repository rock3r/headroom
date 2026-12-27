package dev.sebastiano.headroom.hub.server

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parseUrlEncodedParameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.request.header
import io.ktor.server.response.header

/** Decides which requests from browsers get an answer. [addresses] are from the configuration. */
internal class DashboardGuard(
    private val access: DashboardAccess,
    private val addresses: Set<String>,
) {
    /** Runs [answer] only when the request came to an address where the dashboard may answer. */
    suspend fun checked(call: ApplicationCall, answer: suspend () -> Unit) {
        safeHeaders.forEach { (name, value) -> call.response.header(name, value) }
        val setup = access.setup
        when {
            setup != null && !isOwnAddress(call.host(), setup) ->
                call.refuse(
                    "The hub does not know this address",
                    "Open the hub with the address that you used for the setup. To allow this " +
                        "one too, add it to ${HubConfig.ADDRESSES}.",
                    canGoBack = false,
                )
            setup == null && !call.isLocal() ->
                call.refuse(
                    "Set up the hub in your local network",
                    "The first setup does not work from the internet or through a proxy. Open " +
                        "the hub with its local address.",
                    canGoBack = false,
                )
            else -> answer()
        }
    }

    /** Runs [answer] only for a form that one of the hub's own pages sent. */
    suspend fun checkedForm(call: ApplicationCall, answer: suspend (Parameters) -> Unit) =
        checked(call) {
            val origin = call.request.header(HttpHeaders.Origin)
            val own = "https://${call.request.header(HttpHeaders.Host)}"
            if (!origin.equals(own, ignoreCase = true)) {
                return@checked call.refuse(
                    "The hub did not do this",
                    "The request came from another page. Try again from the dashboard.",
                )
            }
            val form = call.receiveUpTo(MAX_FORM_BYTES)
            if (form == null) {
                call.refuse(
                    "This is too long",
                    "The hub does not accept so much text. Try again with less.",
                    HttpStatusCode.PayloadTooLarge,
                )
            } else {
                // Browsers write a space as a plus, and Ktor does not read it as one.
                val text = form.decodeToString().replace("+", "%20")
                answer(text.parseUrlEncodedParameters())
            }
        }

    /** Like [checked], but leads to the hub's first page without an open session. */
    suspend fun signedIn(call: ApplicationCall, answer: suspend () -> Unit) =
        checked(call) { if (isSignedIn(call)) answer() else call.goTo() }

    /** Like [checkedForm], but leads to the hub's first page without an open session. */
    suspend fun signedInForm(call: ApplicationCall, answer: suspend (Parameters) -> Unit) =
        checkedForm(call) { if (isSignedIn(call)) answer(it) else call.goTo() }

    /** True with an open session. Without one, the hub's first page asks for the password. */
    fun isSignedIn(call: ApplicationCall): Boolean =
        access.setup != null && call.session()?.let(access.sessions::isOpen) ?: false

    private fun isOwnAddress(host: String, setup: SavedSetup): Boolean =
        (addresses + setup.address + machineAddresses()).any { isSameHost(it, host) }

    private fun ApplicationCall.isLocal(): Boolean =
        isLocalAddress(source()) &&
            isLocalHost(host()) &&
            request.headers.names().none { name ->
                proxyHeaders.any { name.startsWith(it, ignoreCase = true) }
            }

    private companion object {
        const val MAX_FORM_BYTES = 8_192L

        val proxyHeaders =
            listOf("Forwarded", "X-Forwarded-", "X-Real-IP", "Via", "CF-Connecting-IP")

        val safeHeaders =
            mapOf(
                "Content-Security-Policy" to
                    "default-src 'none'; style-src 'self'; script-src 'self'; font-src 'self'; " +
                        "img-src 'self'; connect-src 'self'; form-action 'self'; " +
                        "base-uri 'none'; frame-ancestors 'none'",
                "X-Content-Type-Options" to "nosniff",
                // With `no-referrer`, browsers send no real `Origin` with a form.
                "Referrer-Policy" to "same-origin",
            )
    }
}
