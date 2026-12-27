package dev.sebastiano.headroom.hub.server

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.http.parseUrlEncodedParameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.html.respondHtml
import io.ktor.server.request.header
import io.ktor.server.request.receiveChannel
import io.ktor.server.response.header
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.utils.io.readRemaining
import kotlinx.html.HTML
import kotlinx.io.readByteArray

internal const val MIN_PASSWORD = 12

/** What the dashboard says about the hub. */
internal class HubAbout(val hubId: String, val version: String, val fingerprint: String)

/** The pages that a browser opens. [addresses] are the hub's own, as the user configured them. */
internal class Dashboard(
    private val about: HubAbout,
    private val access: DashboardAccess,
    private val addresses: Set<String>,
) {
    fun install(route: Route) {
        with(route) {
            get("/") { call.checked { call.showHome() } }
            // The addresses of the forms, when somebody opens them again as a page.
            listOf("/setup", "/sign-in", "/sign-out").forEach { path ->
                get(path) { call.checked { call.goHome() } }
            }
            dashboardFiles.forEach { file ->
                get("/${file.name}") { call.checked { file.sendTo(call) } }
            }
            get("{path...}") {
                call.checked {
                    call.refuse(
                        "This page does not exist",
                        "The hub has nothing at this address.",
                        HttpStatusCode.NotFound,
                    )
                }
            }
            post("/setup") { call.checkedForm { call.setUp(it) } }
            post("/sign-in") { call.checkedForm { call.signIn(it) } }
            post("/sign-out") {
                call.checkedForm {
                    call.session()?.let(access.sessions::end)
                    call.setCookie("", seconds = 0)
                    call.goHome()
                }
            }
        }
    }

    private suspend fun ApplicationCall.showHome() {
        val session = session()
        when {
            access.setup == null -> page { setupPage() }
            session != null && access.sessions.isOpen(session) -> page { dashboardPage(about) }
            else -> page { signInPage() }
        }
    }

    private suspend fun ApplicationCall.setUp(form: Parameters) {
        val code = form["code"].orEmpty()
        val password = form["password"].orEmpty()
        val problem =
            when {
                password.length < MIN_PASSWORD ->
                    FieldProblem("password", "Use at least $MIN_PASSWORD characters.")
                password != form["repeat"] ->
                    FieldProblem("repeat", "This is not the same password. Type both again.")
                else -> null
            }
        if (problem != null) {
            return page(HttpStatusCode.BadRequest) { setupPage(problem, code) }
        }
        when (val result = access.setUp(code, password, host())) {
            is SetupResult.Done -> {
                setCookie(result.session)
                goHome()
            }
            SetupResult.WrongCode -> {
                val text = "This code is wrong or too old. To get a new one, restart the hub."
                page(HttpStatusCode.Forbidden) { setupPage(FieldProblem("code", text), code) }
            }
            SetupResult.AlreadyDone ->
                page(HttpStatusCode.Forbidden) {
                    signInPage(notice = "This hub is already set up. Sign in with its password.")
                }
        }
    }

    private suspend fun ApplicationCall.signIn(form: Parameters) {
        when (val result = access.signIn(form["password"].orEmpty(), source())) {
            is SignInResult.Done -> {
                setCookie(result.session)
                goHome()
            }
            SignInResult.WrongPassword ->
                page(HttpStatusCode.Forbidden) { signInPage("This password is wrong.") }
            is SignInResult.Wait -> {
                val seconds = result.left.inWholeSeconds + 1
                response.header(HttpHeaders.RetryAfter, seconds.toString())
                page(HttpStatusCode.TooManyRequests) { signInPage(waitSeconds = seconds) }
            }
        }
    }

    /** Runs [answer] only for a form that one of the hub's own pages sent. */
    private suspend fun ApplicationCall.checkedForm(answer: suspend (Parameters) -> Unit) =
        checked {
            val origin = request.header(HttpHeaders.Origin)
            if (!origin.equals("https://${request.header(HttpHeaders.Host)}", ignoreCase = true)) {
                return@checked refuse(
                    "The hub did not do this",
                    "The request came from another page. Try again from the dashboard.",
                )
            }
            // A request does not always say how long its form is, so this counts what really
            // arrives.
            val form = receiveChannel().readRemaining(MAX_FORM_BYTES + 1).readByteArray()
            if (form.size > MAX_FORM_BYTES) {
                refuse(
                    "This is too long",
                    "The hub does not accept so much text. Try again with less.",
                    HttpStatusCode.PayloadTooLarge,
                )
            } else {
                answer(form.decodeToString().parseUrlEncodedParameters())
            }
        }

    /** Runs [answer] only when the request came to an address where the dashboard may answer. */
    private suspend fun ApplicationCall.checked(answer: suspend () -> Unit) {
        safeHeaders.forEach { (name, value) -> response.header(name, value) }
        val setup = access.setup
        when {
            setup != null && !isOwnAddress(setup) ->
                refuse(
                    "The hub does not know this address",
                    "Open the hub with the address that you used for the setup. To allow this " +
                        "one too, add it to ${HubConfig.ADDRESSES}.",
                    canGoBack = false,
                )
            setup == null && !isLocal() ->
                refuse(
                    "Set up the hub in your local network",
                    "The first setup does not work from the internet or through a proxy. Open " +
                        "the hub with its local address.",
                    canGoBack = false,
                )
            else -> answer()
        }
    }

    private fun ApplicationCall.isOwnAddress(setup: SavedSetup): Boolean {
        val host = host()
        return (addresses + setup.address + machineAddresses()).any { isSameHost(it, host) }
    }

    private fun ApplicationCall.isLocal(): Boolean =
        isLocalAddress(source()) &&
            isLocalHost(host()) &&
            request.headers.names().none { name ->
                proxyHeaders.any { name.startsWith(it, ignoreCase = true) }
            }

    private suspend fun ApplicationCall.refuse(
        heading: String,
        reason: String,
        status: HttpStatusCode = HttpStatusCode.Forbidden,
        canGoBack: Boolean = true,
    ) = page(status) { refusedPage(heading, reason, canGoBack) }

    private suspend fun ApplicationCall.page(
        status: HttpStatusCode = HttpStatusCode.OK,
        content: HTML.() -> Unit,
    ) {
        response.header(HttpHeaders.CacheControl, "no-store")
        respondHtml(status) { content() }
    }

    private suspend fun ApplicationCall.goHome() {
        response.header(HttpHeaders.Location, "/")
        respond(HttpStatusCode.SeeOther)
    }

    private fun ApplicationCall.setCookie(
        session: String,
        seconds: Long = Sessions.lifetime.inWholeSeconds,
    ) =
        response.header(
            HttpHeaders.SetCookie,
            "$COOKIE=$session; Path=/; Max-Age=$seconds; Secure; HttpOnly; SameSite=Strict",
        )

    private fun ApplicationCall.session(): String? = request.cookies[COOKIE]

    private fun ApplicationCall.host(): String =
        hostName(request.header(HttpHeaders.Host).orEmpty())

    /** The address at the other end of the connection. No header can change it. */
    private fun ApplicationCall.source(): String = request.local.remoteAddress

    private companion object {
        /** Browsers accept this prefix only for a secure cookie of exactly this host. */
        const val COOKIE = "__Host-headroom-hub"
        const val MAX_FORM_BYTES = 8_192L

        val proxyHeaders =
            listOf("Forwarded", "X-Forwarded-", "X-Real-IP", "Via", "CF-Connecting-IP")

        val safeHeaders =
            mapOf(
                "Content-Security-Policy" to
                    "default-src 'none'; style-src 'self'; script-src 'self'; font-src 'self'; " +
                        "img-src 'self'; form-action 'self'; base-uri 'none'; " +
                        "frame-ancestors 'none'",
                "X-Content-Type-Options" to "nosniff",
                // With `no-referrer`, browsers send no real `Origin` with a form.
                "Referrer-Policy" to "same-origin",
            )
    }
}
