package dev.sebastiano.headroom.hub.server

import kotlin.time.Duration
import kotlinx.html.ButtonType
import kotlinx.html.DD
import kotlinx.html.DL
import kotlinx.html.FORM
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.INPUT
import kotlinx.html.InputType
import kotlinx.html.MAIN
import kotlinx.html.a
import kotlinx.html.body
import kotlinx.html.button
import kotlinx.html.classes
import kotlinx.html.code
import kotlinx.html.dd
import kotlinx.html.div
import kotlinx.html.dl
import kotlinx.html.dt
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.id
import kotlinx.html.img
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.lang
import kotlinx.html.li
import kotlinx.html.link
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.ol
import kotlinx.html.p
import kotlinx.html.role
import kotlinx.html.script
import kotlinx.html.section
import kotlinx.html.span
import kotlinx.html.title

// kotlinx.html escapes all text and all attributes. No page uses `unsafe`.

/** @param code what the user typed before, so that a mistake in the password does not lose it. */
internal fun HTML.setupPage(problem: FieldProblem? = null, code: String = "") =
    page("Set up your hub", hasProblem = problem != null) {
        h1 { +"Set up your hub" }
        div("setup") {
            ol("steps") {
                li {
                    h2 { +"Open the hub's log" }
                    p { +"It has the certificate's fingerprint and the setup code." }
                }
                li {
                    h2 { +"Compare the fingerprint" }
                    p {
                        +"Your browser shows the SHA-256 fingerprint in the details of the "
                        +"certificate. If the two are different, stop: this is not your hub."
                    }
                }
                li {
                    h2 { +"Choose a password" }
                    p { +"You will need it each time you open this dashboard." }
                }
            }
            form(action = "/setup", method = FormMethod.post) {
                field("code", "Setup code", problem, "It works once, for 30 minutes.") {
                    type = InputType.text
                    value = code
                    autoComplete = "off"
                    attributes["autocapitalize"] = "none"
                    attributes["spellcheck"] = "false"
                }
                field("password", "New password", problem, "At least $MIN_PASSWORD characters.") {
                    autoComplete = "new-password"
                    minLength = MIN_PASSWORD.toString()
                }
                field("repeat", "New password again", problem) { autoComplete = "new-password" }
                submit("Set up the hub", busy = "Setting up…")
            }
        }
    }

/** @param waitSeconds how long the browser must wait before the next password, or null. */
internal fun HTML.signInPage(
    problem: String? = null,
    waitSeconds: Long? = null,
    notice: String? = null,
) =
    page("Sign in", narrow = true, hasProblem = problem != null || waitSeconds != null) {
        h1 { +"Sign in" }
        notice?.let { notice(it) }
        if (waitSeconds != null) {
            notice("Too many wrong passwords.") {
                span {
                    attributes["data-wait"] = waitSeconds.toString()
                    +"You can try again in ${waitText(waitSeconds)}."
                }
            }
        }
        form(action = "/sign-in", method = FormMethod.post) {
            field("password", "Password", problem?.let { FieldProblem("password", it) }) {
                autoComplete = "current-password"
                autoFocus = true
            }
            submit("Sign in", busy = "Signing in…")
        }
    }

/** What the hub's first page says once, after the user has done something. */
internal enum class HomeNotice(val key: String, val text: String) {
    Refused("refused", "The device was refused. It cannot use this hub."),
    Removed("removed", "The device was removed. It cannot use this hub any more."),
}

/**
 * @param notice what has just happened, or null.
 * @param age how long ago a time was.
 */
internal fun HTML.dashboardPage(
    about: HubAbout,
    devices: List<DeviceEntity>,
    notice: String?,
    age: (Long) -> Duration,
) =
    page("Your hub", signedIn = true) {
        h1 { +"Your hub" }
        if (notice != null) {
            div("notice good") {
                role = "status"
                +notice
            }
        }
        devicesSection(devices, age)
        section {
            h2 { +"Accounts" }
            div("empty") { p { +"This version of the hub cannot have accounts yet." } }
        }
        section {
            h2 { +"About this hub" }
            dl("rows") {
                row("Version") { +about.version }
                row("Certificate fingerprint") {
                    code("fingerprint") {
                        // Whole groups go to the next line. A copy still has the plain text.
                        about.fingerprint.chunked(FINGERPRINT_GROUP).forEach { span { +it } }
                    }
                    div("hint") { +"SHA-256" }
                }
                row("Hub ID") { code { +about.hubId } }
            }
        }
    }

private fun DL.row(name: String, value: DD.() -> Unit) = div {
    this@row.dt { +name }
    this@row.dd { value() }
}

/** @param canGoBack true when the hub's first page would work for this browser. */
internal fun HTML.refusedPage(heading: String, reason: String, canGoBack: Boolean) =
    page(heading, narrow = true) {
        h1 { +heading }
        p { +reason }
        if (canGoBack) p { a(href = "/") { +"Go to the hub's dashboard" } }
    }

internal fun HTML.page(
    heading: String,
    narrow: Boolean = false,
    signedIn: Boolean = false,
    hasProblem: Boolean = false,
    content: MAIN.() -> Unit,
) {
    lang = "en"
    head {
        title("${if (hasProblem) "Problem: " else ""}$heading – Headroom Hub")
        meta(name = "viewport", content = "width=device-width, initial-scale=1, viewport-fit=cover")
        for ((scheme, colour) in listOf("light" to "#f8fafe", "dark" to "#0d0f14")) {
            meta(name = "theme-color", content = colour) {
                attributes["media"] = "(prefers-color-scheme: $scheme)"
            }
        }
        link(rel = "icon", href = "/icon.svg", type = "image/svg+xml")
        link(rel = "stylesheet", href = "/style.css")
        script(src = "/dashboard.js") { defer = true }
    }
    body {
        if (narrow) classes = setOf("narrow")
        header {
            div("brand") {
                img(src = "/icon.svg", alt = "")
                span { +"Headroom Hub" }
            }
            if (signedIn) {
                form(action = "/sign-out", method = FormMethod.post) {
                    button(type = ButtonType.submit, classes = "secondary") { +"Sign out" }
                }
            }
        }
        main { content() }
    }
}

private fun FlowContent.notice(text: String, more: FlowContent.() -> Unit = {}) =
    div("notice") {
        div {
            role = "alert"
            +text
        }
        more()
    }

/** A password field, unless [configure] makes it another one. */
private fun FORM.field(
    id: String,
    text: String,
    problem: FieldProblem?,
    hint: String? = null,
    configure: INPUT.() -> Unit,
) {
    val own = problem?.takeIf { it.field == id }
    div(if (id == "code") "code" else null) {
        label {
            htmlFor = id
            +text
        }
        div("box") {
            input(type = InputType.password, name = id) {
                this.id = id
                required = true
                configure()
                if (own != null) {
                    autoFocus = true
                    attributes["aria-invalid"] = "true"
                }
                if (own != null || hint != null) attributes["aria-describedby"] = "$id-help"
            }
        }
        val help = own?.text ?: hint
        if (help != null) {
            div(if (own != null) "problem" else "hint") {
                this.id = "$id-help"
                +help
            }
        }
    }
}

private fun FORM.submit(text: String, busy: String) =
    button(type = ButtonType.submit, classes = "primary") {
        attributes["data-busy"] = busy
        +text
    }

/** The same words as in `dashboard.js`. */
private fun waitText(seconds: Long): String =
    when {
        seconds > SHOW_MINUTES_AFTER -> "${(seconds + SECONDS - 1) / SECONDS} minutes"
        seconds == 1L -> "1 second"
        else -> "$seconds seconds"
    }

private const val SHOW_MINUTES_AFTER = 90
private const val SECONDS = 60

/** Eight pairs with their colons. */
private const val FINGERPRINT_GROUP = 24
