package dev.sebastiano.headroom.hub.server

import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.header
import io.ktor.server.response.respondText
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path

/**
 * A new password for an owner who has forgotten the old one.
 *
 * The owner makes a file in the hub's data folder. The hub then writes a code to its log. Both need
 * the computer that runs the hub, and the browser alone can do nothing. The file only asks: it is
 * empty, and the code never gets into a file.
 */
internal class PasswordReset(
    folder: Path,
    private val access: DashboardAccess,
    private val guard: DashboardGuard,
    private val links: LinkLog,
) {
    private val requestFile = folder.toAbsolutePath().normalize().resolve("reset-password")

    /** Writes a new code to the log when the owner has asked for one. */
    fun look() {
        // Without a password, the setup is what the owner needs.
        if (access.setup != null && takeRequest()) {
            links.write(LogLink.NewPassword, access.offerReset())
        }
    }

    fun install(route: Route) {
        with(route) {
            get(PATH) { guard.checked(call) { call.show() } }
            get("$PATH/state") {
                guard.checked(call) {
                    look()
                    call.response.header(HttpHeaders.CacheControl, "no-store")
                    call.respondText(state())
                }
            }
            post(PATH) { guard.checkedForm(call) { call.reset(it) } }
        }
    }

    private suspend fun ApplicationCall.show() {
        look()
        when {
            access.setup == null -> goTo()
            access.resetCode == null ->
                page { resetHelpPage(touchCommand("$requestFile"), state()) }
            else -> page { newPasswordPage() }
        }
    }

    private suspend fun ApplicationCall.reset(form: Parameters) {
        val code = form["code"].orEmpty()
        val password = form["password"].orEmpty()
        val problem = codeProblem(code, "Type the code.") ?: newPasswordProblem(password)
        if (problem != null) {
            return page(HttpStatusCode.BadRequest) { newPasswordPage(problem, code) }
        }
        when (val result = access.reset(code, password, source())) {
            is CodeResult.Done -> {
                setCookie(result.session)
                goTo("/?${HomeNotice.NewPassword.key}")
            }
            is CodeResult.Wait -> {
                val wait = mustWait("code", "Too many wrong codes.", result.left)
                response.header(HttpHeaders.RetryAfter, wait.waitSeconds.toString())
                page(HttpStatusCode.TooManyRequests) { newPasswordPage(wait, code) }
            }
            CodeResult.WrongCode,
            CodeResult.NotOffered -> {
                val wrong = FieldProblem("code", "This code is wrong or too old.")
                page(HttpStatusCode.Forbidden) { newPasswordPage(wrong, code) }
            }
        }
    }

    private fun state() = if (access.resetCode == null) "none" else "ready"

    private fun takeRequest(): Boolean =
        try {
            // Only one of two requests at the same time gets true.
            Files.deleteIfExists(requestFile)
        } catch (_: IOException) {
            false
        }

    companion object {
        const val PATH = "/reset-password"
    }
}

/** The hub's folder belongs to the hub's own user, so the owner needs `sudo`. */
internal fun touchCommand(file: String): String {
    val isPlain = file.all { it.isLetterOrDigit() || it in "/._-" }
    return "sudo touch " + if (isPlain) file else "'${file.replace("'", "'\\''")}'"
}
