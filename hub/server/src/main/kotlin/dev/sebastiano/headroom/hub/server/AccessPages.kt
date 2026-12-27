package dev.sebastiano.headroom.hub.server

import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.InputType
import kotlinx.html.a
import kotlinx.html.details
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.li
import kotlinx.html.p
import kotlinx.html.strong
import kotlinx.html.summary
import kotlinx.html.ul

/** @param code what the user typed before, so that a mistake in the password does not lose it. */
internal fun HTML.setupPage(problem: FieldProblem? = null, code: String = "") =
    page("Set up your hub", narrow = true, hasProblem = problem != null) {
        h1 { +"Set up your hub" }
        p { +"Choose a password. You need it each time you open this dashboard." }
        codeForm(LogLink.Setup, "Setup code", problem, code, "Set up the hub", "Setting up…")
        certificateHelp()
    }

/** A page cannot prove its own certificate, so it does not show the fingerprint. */
private fun FlowContent.certificateHelp() = details {
    summary { +"Check that this is really your hub" }
    p {
        +"Your browser warned you about this page, because the hub made its own certificate. The "
        +"hub's log has the certificate's SHA-256 fingerprint. Compare it with the one that your "
        +"browser shows. If the two are different, stop: this is not your hub."
    }
    ul {
        li {
            strong { +"Chrome and Edge: " }
            +"select “Not secure” next to the address, then the certificate."
        }
        li {
            strong { +"Firefox: " }
            +"select the padlock, “Connection not secure”, “More information”, “View Certificate”."
        }
        li {
            strong { +"Safari: " }
            +"select “Show Details” in the warning, then “view the certificate”."
        }
    }
}

internal fun HTML.signInPage(problem: FieldProblem? = null, notice: String? = null) =
    page("Sign in", narrow = true, hasProblem = problem != null) {
        h1 { +"Sign in" }
        notice?.let { notice(it) }
        form(action = "/sign-in", method = FormMethod.post) {
            field("password", "Password", problem) {
                autoComplete = "current-password"
                autoFocus = true
            }
            submit("Sign in", busy = "Signing in…")
        }
        p("after") { a(href = PasswordReset.PATH) { +"Forgot password?" } }
    }

/** @param command makes the file that asks the hub for a code. */
internal fun HTML.resetHelpPage(command: String, state: String) =
    page("Forgot password?", narrow = true) {
        h1 { +"Forgot password?" }
        p { +"Run this command on the computer that runs the hub:" }
        copyField("command", "Command", command)
        p("task") {
            +"The hub then writes a link to its log. Open it to choose a new password. "
            +"Your devices stay connected."
        }
        p("hint") { +"If the hub runs in a container, run the command in there, without sudo." }
        watch("${PasswordReset.PATH}/state", state, "Waiting for the command")
        p("after") { a(href = "/") { +"Back to sign in" } }
    }

internal fun HTML.newPasswordPage(problem: FieldProblem? = null, code: String = "") =
    page("Choose a new password", narrow = true, hasProblem = problem != null) {
        h1 { +"Choose a new password" }
        p { +"This signs out all browsers. Your devices stay connected." }
        codeForm(LogLink.NewPassword, "Code", problem, code, "Change password", "Changing…")
        p("after") { a(href = "/") { +"Back to sign in" } }
    }

private fun FlowContent.codeForm(
    link: LogLink,
    label: String,
    problem: FieldProblem?,
    code: String,
    text: String,
    busy: String,
) =
    form(action = link.path, method = FormMethod.post) {
        field("code", label, problem, "It is in the hub's log.") {
            type = InputType.text
            value = code
            autoComplete = "off"
            autoFocus = code.isEmpty()
            placeholder = "XXXX-XXXX"
            attributes["autocapitalize"] = "characters"
            attributes["spellcheck"] = "false"
        }
        field("password", "New password", problem, "At least $MIN_PASSWORD characters.") {
            autoComplete = "new-password"
        }
        submit(text, busy)
    }
