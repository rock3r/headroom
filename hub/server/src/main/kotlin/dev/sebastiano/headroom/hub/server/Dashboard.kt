package dev.sebastiano.headroom.hub.server

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post

internal const val MIN_PASSWORD = 12

/** What the dashboard says about the hub. */
internal class HubAbout(val hubId: String, val version: String, val fingerprint: String) {
    /** As the protocol writes it. */
    val plainFingerprint: String = fingerprint.replace(":", "").lowercase()
}

/** The pages that a browser opens. */
internal class Dashboard(
    private val about: HubAbout,
    private val access: DashboardAccess,
    private val guard: DashboardGuard,
    private val pairing: Pairing,
    private val devices: DashboardDevices,
) {
    fun install(route: Route) {
        with(route) {
            get("/") { guard.checked(call) { call.showHome() } }
            // The addresses of the forms, when somebody opens them again as a page.
            listOf("/setup", "/sign-in", "/sign-out").forEach { path ->
                get(path) { guard.checked(call) { call.goTo() } }
            }
            dashboardFiles.forEach { file ->
                get("/${file.name}") { guard.checked(call) { file.sendTo(call) } }
            }
            get("{path...}") {
                guard.checked(call) {
                    call.refuse(
                        "This page does not exist",
                        "The hub has nothing at this address.",
                        HttpStatusCode.NotFound,
                    )
                }
            }
            post("/setup") { guard.checkedForm(call) { call.setUp(it) } }
            post("/sign-in") { guard.checkedForm(call) { call.signIn(it) } }
            post("/sign-out") {
                guard.checkedForm(call) {
                    call.session()?.let(access.sessions::end)
                    call.setCookie("", seconds = 0)
                    call.goTo()
                }
            }
            devices.install(this)
        }
    }

    private suspend fun ApplicationCall.showHome() {
        when {
            access.setup == null -> page { setupPage() }
            guard.isSignedIn(this) -> {
                val all = pairing.devices()
                val query = request.queryParameters
                val added = all.find { it.id == query["added"] && it.number == null }
                val notice = HomeNotice.entries.find { it.key in query }
                val text = added?.let { "${it.name} is connected." } ?: notice?.text
                page { dashboardPage(about, all, text, pairing::age) }
            }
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
                goTo()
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
                goTo()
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
}
