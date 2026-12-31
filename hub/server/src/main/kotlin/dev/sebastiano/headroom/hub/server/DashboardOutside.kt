package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.INPUT
import kotlinx.html.InputType
import kotlinx.html.MAIN
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.p
import kotlinx.html.section

/** The page where the owner opens a way to the hub from other networks. */
internal class DashboardOutside(
    private val guard: DashboardGuard,
    private val outside: HubOutside,
) {
    fun install(route: Route) {
        with(route) {
            get(PATH) { guard.signedIn(call) { call.page { outsidePage(outside.access) } } }
            post(PATH) { guard.signedInForm(call) { call.turnOn(it) } }
            post(OFF) {
                guard.signedInForm(call) {
                    outside.turnOff()
                    call.goTo(PATH)
                }
            }
        }
    }

    private suspend fun ApplicationCall.turnOn(form: Parameters) {
        val typed =
            OutsideAccess(
                    host = form[HOST].orEmpty().hostOnly(),
                    clientId = form[ID].orEmpty().withoutHeader(OutsideAccess.ID_HEADER),
                    clientSecret =
                        form[SECRET].orEmpty().withoutHeader(OutsideAccess.SECRET_HEADER),
                )
                .withSavedSecret()
        val problem = typed.mistake() ?: outside.turnOn(typed).problem()
        if (problem == null) goTo(PATH)
        else {
            page(HttpStatusCode.UnprocessableEntity) {
                outsidePage(outside.access, typed, problem)
            }
        }
    }

    /** The page shows dots for a saved secret. Nothing typed over them means that it stays. */
    private fun OutsideAccess.withSavedSecret(): OutsideAccess {
        val saved = outside.access?.takeIf { it.clientId == clientId }
        return if (clientSecret.isEmpty() && saved != null) copy(clientSecret = saved.clientSecret)
        else this
    }

    companion object {
        const val PATH = "/outside"
        const val OFF = "$PATH/off"
        const val HOST = "host"
        const val ID = "client-id"
        const val SECRET = "client-secret"
    }
}

/** People paste the whole address of a page. */
private fun String.hostOnly(): String =
    trim().lowercase().removePrefix("https://").substringBefore('/').removeSuffix(".")

/** Cloudflare shows each part of the token as a whole header. */
private fun String.withoutHeader(name: String): String =
    trim()
        .let { if (it.startsWith("$name:", ignoreCase = true)) it.drop(name.length + 1) else it }
        .trim()

private fun OutsideAccess.mistake(): FieldProblem? =
    when {
        !OutsideAccess.isPublicName(host) ->
            FieldProblem(DashboardOutside.HOST, "Enter a full name, such as hub.example.com.")
        !OutsideAccess.isTokenPart(clientId) ->
            FieldProblem(DashboardOutside.ID, "Enter the client ID of the service token.")
        !OutsideAccess.isTokenPart(clientSecret) ->
            FieldProblem(DashboardOutside.SECRET, "Enter the client secret of the service token.")
        else -> null
    }

private fun OutsideResult.problem(): FieldProblem? =
    when (this) {
        OutsideResult.Works -> null
        OutsideResult.NoAnswer ->
            FieldProblem(DashboardOutside.HOST, "Nothing answers here. Check the name.")
        OutsideResult.Open ->
            FieldProblem(
                DashboardOutside.HOST,
                "Everybody can reach the hub here. Protect this name with Cloudflare Access first.",
            )
        OutsideResult.TokenRefused ->
            FieldProblem(
                DashboardOutside.SECRET,
                "Cloudflare refused this token. Check the ID, the secret and the Access policy.",
            )
        OutsideResult.TunnelDown ->
            FieldProblem(
                DashboardOutside.HOST,
                "Cloudflare cannot reach the hub. Check that the tunnel runs.",
            )
        OutsideResult.NotThisHub ->
            FieldProblem(
                DashboardOutside.HOST,
                "This name leads to something else. Check the service of the tunnel.",
            )
    }

/** @param typed what the owner has just sent. The page never shows a secret again. */
private fun HTML.outsidePage(
    current: OutsideAccess?,
    typed: OutsideAccess? = null,
    problem: FieldProblem? = null,
) {
    val heading = if (current == null) "Use the hub away from home" else "Access from outside is on"
    page(heading, signedIn = true, narrow = true, hasProblem = problem != null) {
        h1 { +heading }
        if (current == null) {
            p("evidence") {
                +"Your devices can reach this hub through a Cloudflare Tunnel. "
                +"Cloudflare Access lets in only devices that have a service token. "
                a(href = GUIDE) {
                    attributes["rel"] = "noreferrer"
                    +"Read how to set it up"
                }
            }
            outsideForm(typed, problem, "Check and turn on", hasSecret = false)
        } else {
            p("evidence") {
                +"Your devices use ${current.host} when they cannot reach the hub directly. "
                +"Each device learns this the next time it connects at home."
            }
            turnOff()
            section {
                h2 { +"Change the name or the token" }
                val values = typed ?: current
                val hasSecret = values.clientId == current.clientId
                outsideForm(values, problem, "Check and save", hasSecret)
            }
        }
        p("after") { a(href = DashboardSettings.PATH) { +"Back to the settings" } }
    }
}

private fun MAIN.turnOff() =
    form(action = DashboardOutside.OFF, method = FormMethod.post) {
        button(type = ButtonType.submit, classes = "secondary") {
            attributes["data-busy"] = "Turning off…"
            +"Turn off"
        }
        p("hint") {
            +"Your devices then forget the name and the token when they connect again. "
            +"To block the token at once, delete it in Cloudflare."
        }
    }

private fun FlowContent.outsideForm(
    values: OutsideAccess?,
    problem: FieldProblem?,
    button: String,
    hasSecret: Boolean,
) =
    form(action = DashboardOutside.PATH, method = FormMethod.post) {
        field(
            DashboardOutside.HOST,
            "Public name",
            problem,
            "The name that leads to your tunnel.",
        ) {
            plainText(values?.host)
            placeholder = "hub.example.com"
            attributes["inputmode"] = "url"
        }
        field(
            DashboardOutside.ID,
            "Client ID of the service token",
            problem,
            "It ends in .access.",
        ) {
            plainText(values?.clientId)
        }
        field(
            DashboardOutside.SECRET,
            "Client secret",
            problem,
            if (hasSecret) "Saved. To replace it, enter a new one."
            else "The hub checks everything before it saves it.",
        ) {
            required = !hasSecret
            if (hasSecret) {
                placeholder = "•".repeat(DOTS)
                attributes["data-saved"] = ""
            }
            attributes["data-secret"] = ""
            attributes["autocomplete"] = "off"
        }
        submit(button, "Checking…")
    }

private fun INPUT.plainText(text: String?) {
    type = InputType.text
    required = true
    value = text.orEmpty()
    attributes["autocomplete"] = "off"
    attributes["autocapitalize"] = "none"
    attributes["spellcheck"] = "false"
}

private const val DOTS = 24
private const val GUIDE = "https://github.com/rock3r/headroom/blob/main/docs/HUB-AWAY-FROM-HOME.md"
