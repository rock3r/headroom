package dev.sebastiano.headroom.hub.server

import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.InputType
import kotlinx.html.MAIN
import kotlinx.html.body
import kotlinx.html.button
import kotlinx.html.code
import kotlinx.html.dd
import kotlinx.html.div
import kotlinx.html.dl
import kotlinx.html.dt
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.head
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.lang
import kotlinx.html.link
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.p
import kotlinx.html.role
import kotlinx.html.title

// kotlinx.html escapes all text and all attributes. No page uses `unsafe`.

internal fun HTML.setupPage(problem: String?) =
    page("Set up Headroom Hub", problem) {
        p { +"The setup code is in the hub's log. It is valid for 30 minutes and works once." }
        p {
            +"The log also has the SHA-256 fingerprint of the hub's certificate. Compare it with "
            +"the one that your browser shows before you choose a password."
        }
        form(action = "/setup", method = FormMethod.post) {
            field("code", "Setup code", InputType.text, "off")
            field("password", "New password, at least $MIN_PASSWORD characters", complete = NEW)
            field("repeat", "The same password again", complete = NEW)
            submit("Set up")
        }
    }

internal fun HTML.signInPage(problem: String?) =
    page("Headroom Hub", problem) {
        form(action = "/sign-in", method = FormMethod.post) {
            field("password", "Password", complete = "current-password")
            submit("Sign in")
        }
    }

internal fun HTML.dashboardPage(about: HubAbout) =
    page("Headroom Hub", problem = null) {
        h2 { +"Accounts and devices" }
        p { +"This version of the hub cannot have accounts or devices yet." }
        h2 { +"About this hub" }
        dl {
            dt { +"Version" }
            dd { +about.version }
            dt { +"SHA-256 fingerprint of the certificate" }
            dd { code { +about.fingerprint } }
            dt { +"Hub ID" }
            dd { code { +about.hubId } }
        }
        form(action = "/sign-out", method = FormMethod.post) { submit("Sign out") }
    }

internal fun HTML.refusedPage(reason: String) = page("Headroom Hub", reason) {}

private fun HTML.page(heading: String, problem: String?, content: MAIN.() -> Unit) {
    lang = "en"
    head {
        title(heading)
        meta(name = "viewport", content = "width=device-width, initial-scale=1")
        link(rel = "stylesheet", href = "/style.css")
    }
    body {
        main {
            h1 { +heading }
            if (problem != null) {
                p("problem") {
                    role = "alert"
                    +problem
                }
            }
            content()
        }
    }
}

private fun FlowContent.field(
    id: String,
    text: String,
    type: InputType = InputType.password,
    complete: String,
) {
    div {
        label {
            htmlFor = id
            +text
        }
        input(type = type, name = id) {
            this.id = id
            required = true
            attributes["autocomplete"] = complete
        }
    }
}

private fun FlowContent.submit(text: String) = button(type = ButtonType.submit) { +text }

private const val NEW = "new-password"

internal val dashboardStyle: String =
    """
    :root { color-scheme: light dark; --line: #8886; --accent: #2f5fd0; --problem: #b3261e; }
    @media (prefers-color-scheme: dark) { :root { --accent: #3f6fe0; --problem: #ffb4ab; } }
    * { box-sizing: border-box; }
    body { margin: 0; font: 1rem/1.5 system-ui, sans-serif; }
    main { max-width: 34rem; margin: 0 auto; padding: 2rem 1rem; }
    h1 { font-size: 1.6rem; line-height: 1.2; }
    h2 { font-size: 1.1rem; margin: 2rem 0 0; }
    label { display: block; margin: 1rem 0 .25rem; }
    input { width: 100%; padding: .6rem; font: inherit; border: 1px solid var(--line);
      border-radius: .5rem; }
    button { margin: 1.5rem 0 0; padding: .6rem 1.2rem; font: inherit; font-weight: 600;
      color: #fff; background: var(--accent); border: 0; border-radius: .5rem; cursor: pointer; }
    :focus-visible { outline: 3px solid var(--accent); outline-offset: 2px; }
    dt { margin-top: 1rem; font-weight: 600; }
    dd { margin: 0; }
    code { overflow-wrap: anywhere; }
    .problem { color: var(--problem); font-weight: 600; }
    """
        .trimIndent()
