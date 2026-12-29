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
internal class HubAbout(
    val hubId: String,
    val version: String,
    val fingerprint: String,
    val canUpdate: Boolean,
) {
    /** As the protocol writes it. */
    val plainFingerprint: String = fingerprint.replace(":", "").lowercase()
}

/**
 * The pages that a browser opens.
 *
 * @param parts what else has pages.
 */
internal class Dashboard(
    private val about: HubAbout,
    private val access: DashboardAccess,
    private val guard: DashboardGuard,
    private val accounts: HubAccounts,
    private val devices: DashboardDevices,
    private val updates: HubUpdates,
    private val parts: List<(Route) -> Unit>,
) {
    fun install(route: Route) {
        with(route) {
            get("/") { guard.checked(call) { call.showHome() } }
            get(HOME_STATE) { guard.signedIn(call) { call.state(home().state) } }
            // The addresses of the forms, when somebody opens them again as a page.
            listOf("/sign-in", "/sign-out").forEach { path ->
                get(path) { guard.checked(call) { call.goTo() } }
            }
            get(LogLink.Setup.path) {
                guard.checked(call) {
                    if (access.setup == null) call.page { setupPage() } else call.goTo()
                }
            }
            get(ABOUT) {
                guard.checked(call) {
                    if (guard.isSignedIn(call)) call.page { aboutPage(about, call.address()) }
                    else call.goTo()
                }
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
            parts.forEach { it(this) }
        }
    }

    private suspend fun ApplicationCall.showHome() {
        when {
            access.setup == null -> page { setupPage() }
            guard.isSignedIn(this) -> {
                val home = home()
                val query = request.queryParameters
                val added = home.devices.all.find { it.id == query["added"] && it.number == null }
                val notice = HomeNotice.entries.find { it.key in query }
                val text = added?.let { "${it.name} is connected." } ?: notice?.text
                page { dashboardPage(about, address(), home, text) }
            }
            else -> page { signInPage() }
        }
    }

    private suspend fun home(): Home = Home(accounts.list(), devices.list(), updates.status.value)

    private suspend fun ApplicationCall.setUp(form: Parameters) {
        val code = form["code"].orEmpty()
        val password = form["password"].orEmpty()
        val problem = codeProblem(code, "Type the setup code.") ?: newPasswordProblem(password)
        if (problem != null) {
            return page(HttpStatusCode.BadRequest) { setupPage(problem, code) }
        }
        when (val result = access.setUp(code, password, host(), source())) {
            is CodeResult.Done -> {
                setCookie(result.session)
                goTo()
            }
            is CodeResult.Wait -> {
                val wait = mustWait("code", "Too many wrong codes.", result.left)
                response.header(HttpHeaders.RetryAfter, wait.waitSeconds.toString())
                page(HttpStatusCode.TooManyRequests) { setupPage(wait, code) }
            }
            CodeResult.WrongCode -> {
                val text = "This code is wrong or too old. A restart of the hub makes a new one."
                page(HttpStatusCode.Forbidden) { setupPage(FieldProblem("code", text), code) }
            }
            CodeResult.NotOffered ->
                page(HttpStatusCode.Forbidden) {
                    signInPage(notice = "This hub is already set up. Sign in with its password.")
                }
        }
    }

    private suspend fun ApplicationCall.signIn(form: Parameters) {
        val password = form["password"].orEmpty()
        if (password.isEmpty()) {
            val empty = FieldProblem("password", "Type the password.")
            return page(HttpStatusCode.BadRequest) { signInPage(empty) }
        }
        when (val result = access.signIn(password, source())) {
            is SignInResult.Done -> {
                setCookie(result.session)
                goTo()
            }
            SignInResult.WrongPassword -> {
                val wrong = FieldProblem("password", "This password is wrong.")
                page(HttpStatusCode.Forbidden) { signInPage(wrong) }
            }
            is SignInResult.Wait -> {
                val wait = mustWait("password", "Too many wrong passwords.", result.left)
                response.header(HttpHeaders.RetryAfter, wait.waitSeconds.toString())
                page(HttpStatusCode.TooManyRequests) { signInPage(wait) }
            }
        }
    }

    companion object {
        const val ABOUT = "/about"
        const val HOME_STATE = "/home/state"
    }
}
