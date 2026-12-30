package dev.sebastiano.headroom.hub.server

import kotlinx.html.ButtonType
import kotlinx.html.DD
import kotlinx.html.DL
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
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
import kotlinx.html.head
import kotlinx.html.header
import kotlinx.html.img
import kotlinx.html.lang
import kotlinx.html.link
import kotlinx.html.main
import kotlinx.html.meta
import kotlinx.html.nav
import kotlinx.html.p
import kotlinx.html.role
import kotlinx.html.script
import kotlinx.html.span
import kotlinx.html.title

// kotlinx.html escapes all text and all attributes. No page uses `unsafe`.

/**
 * Starts with how things stand, and then shows the accounts and the devices.
 *
 * @param address where this browser found the hub.
 * @param notice what has just happened, or null.
 */
internal fun HTML.dashboardPage(about: HubAbout, address: String, home: Home, notice: String?) =
    page(home.verdict, signedIn = true) {
        h1 { +home.verdict }
        p("evidence") { +"Headroom Hub ${about.version} at $address" }
        if (notice != null) {
            div("notice good") {
                role = "status"
                +notice
            }
        }
        checkResetsNews(home.accounts)
        updateNews(home.update)
        accountsSection(home.accounts, home.devices.age)
        devicesSection(home.devices, isNext = home.accounts.isNotEmpty())
        // Empty while the hub answers.
        p("offline") {
            role = "status"
            attributes["data-watch"] = Dashboard.HOME_STATE
            attributes["data-state"] = home.key
        }
    }

internal fun HTML.aboutPage(about: HubAbout, address: String) =
    page("About this hub", signedIn = true, path = Dashboard.ABOUT) {
        h1 { +"About this hub" }
        dl("rows") {
            row("Version") {
                +about.version
                if (about.canUpdate) {
                    +" "
                    a(href = DashboardUpdate.PATH) { +"Updates" }
                }
            }
            row("Address", address) { +address }
            row("Certificate fingerprint", about.fingerprint) {
                code("fingerprint") {
                    // Whole groups go to the next line. A copy still has the plain text.
                    about.fingerprint.chunked(FINGERPRINT_GROUP).forEach { span { +it } }
                }
                div("hint") { +"SHA-256" }
            }
            row("Hub ID", about.hubId) { code { +about.hubId } }
        }
        p("after") { a(href = "/") { +"Back to the dashboard" } }
    }

/** @param copied what the row's button copies, or null for no button. */
private fun DL.row(name: String, copied: String? = null, value: DD.() -> Unit) = div {
    this@row.dt { +name }
    this@row.dd {
        div { this@dd.value() }
        copied?.let { copyButton(it, name) }
    }
}

/** @param canGoBack true when the hub's first page would work for this browser. */
internal fun HTML.refusedPage(heading: String, reason: String, canGoBack: Boolean) =
    page(heading, narrow = true) {
        h1 { +heading }
        p { +reason }
        if (canGoBack) p { a(href = "/") { +"Go to the hub's dashboard" } }
    }

/** @param path the address of this page, if the bar at the top has a link to it. */
internal fun HTML.page(
    heading: String,
    narrow: Boolean = false,
    signedIn: Boolean = false,
    hasProblem: Boolean = false,
    path: String? = null,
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
            // Without an address it is only text.
            a(href = if (signedIn) "/" else null, classes = "brand") {
                img(src = "/icon.svg", alt = "")
                span { +"Headroom Hub" }
            }
            if (signedIn) signedInBar(path)
        }
        main { content() }
    }
}

private fun FlowContent.signedInBar(path: String?) =
    div("bar") {
        nav {
            for ((target, name) in
                listOf(DashboardSettings.PATH to "Settings", Dashboard.ABOUT to "About")) {
                a(href = target, classes = "button quiet") {
                    if (target == path) attributes["aria-current"] = "page"
                    +name
                }
            }
        }
        form(action = "/sign-out", method = FormMethod.post) {
            button(type = ButtonType.submit, classes = "quiet") { +"Sign out" }
        }
    }

internal fun FlowContent.notice(text: String) =
    div("notice") {
        role = "alert"
        +text
    }

/** Eight pairs with their colons. */
private const val FINGERPRINT_GROUP = 24
