package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.HubUpdateState
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlin.time.Clock
import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.MAIN
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.p
import kotlinx.html.role

/** The page where the owner updates the hub. */
internal class DashboardUpdate(
    private val guard: DashboardGuard,
    private val updates: HubUpdates,
    private val clock: Clock,
) {
    fun install(route: Route) {
        // Without the launcher, the hub does not know if there is a newer version.
        if (!updates.canUpdate) return
        with(route) {
            get(PATH) {
                guard.signedIn(call) {
                    val status = updates.status.value
                    val age = status.lookedAt?.let { agoText((clock.now() - it).inWholeSeconds) }
                    call.page { updatePage(updates.current, status, age) }
                }
            }
            get(STATE) { guard.signedIn(call) { call.state(updates.status.value.pageKey) } }
            post(PATH) {
                guard.signedInForm(call) {
                    updates.begin()
                    call.goTo(PATH)
                }
            }
            post(LOOK) {
                guard.signedInForm(call) {
                    updates.look()
                    call.goTo(PATH)
                }
            }
        }
    }

    companion object {
        const val PATH = "/version"
        const val STATE = "$PATH/state"
        const val LOOK = "$PATH/look"
    }
}

/** Changes exactly when the news on the first page must change. */
internal val UpdateStatus.key: String
    get() = "$step ${newer?.build} ${message?.encodeToByteArray()?.toHexString()} $couldNotLook"

/** The page of the update also says when the hub last looked. */
private val UpdateStatus.pageKey: String
    get() = "$key $lookedAt"

/** What the first page says about the hub's own version. Null when there is no news. */
internal val UpdateStatus.news: String?
    get() =
        when {
            step.isInProgress -> "The hub updates itself."
            step == HubUpdateState.Failed -> "The last update of the hub did not work."
            newer != null -> "Version ${newer.name} of the hub is ready."
            else -> null
        }

internal fun FlowContent.updateNews(status: UpdateStatus) {
    val news = status.news ?: return
    div("notice calm") {
        +"$news "
        a(href = DashboardUpdate.PATH) {
            +(if (status.step == HubUpdateState.Idle) "Update the hub" else "See details")
        }
    }
}

private fun HTML.updatePage(current: HubVersion, status: UpdateStatus, age: String?) {
    val newer = status.newer
    val heading =
        when {
            status.step.isInProgress -> "The hub updates itself"
            status.step == HubUpdateState.Failed -> "The update did not work"
            newer != null -> "Version ${newer.name} is ready"
            status.lookedAt == null -> "Hub version ${current.name}"
            else -> "The hub is up to date"
        }
    page(heading, narrow = true, signedIn = true) {
        h1 { +heading }
        when {
            status.step.isInProgress -> progress(status)
            newer != null -> offer(current, newer, status.message)
            else -> upToDate(current, status, age)
        }
        if (!status.step.isInProgress) p("after") { a(href = "/") { +"Back to the dashboard" } }
        p("offline") {
            role = "status"
            attributes["data-watch"] = DashboardUpdate.STATE
            attributes["data-state"] = status.pageKey
            // An update always comes to a moment without an answer.
            if (status.step.isInProgress) {
                attributes["data-offline"] = "The hub restarts. This page comes back by itself."
            }
        }
    }
}

private fun MAIN.progress(status: UpdateStatus) {
    val name = status.newer?.name?.let { "version $it" } ?: "the new version"
    p("waiting") {
        +when (status.step) {
            HubUpdateState.Downloading -> "The hub downloads $name."
            HubUpdateState.Waiting -> "The hub checks $name."
            else -> "The hub installs $name and restarts."
        }
    }
    p("hint") { +"Your devices show their last numbers until the hub is back." }
}

private fun MAIN.offer(current: HubVersion, newer: HubVersion, problem: String?) {
    if (problem != null) notice(problem)
    p("evidence") {
        +"This hub has version ${current.name}. "
        a(href = RELEASES) {
            attributes["rel"] = "noreferrer"
            +"What is new"
        }
    }
    p("after") {
        +"The hub does not answer for about a minute. After that, sign in here again. "
        +"If the new version does not start, the hub goes back to ${current.name} with all its data."
    }
    form(action = DashboardUpdate.PATH, method = FormMethod.post) {
        submit(if (problem == null) "Update now" else "Try ${newer.name} again", "Starting…")
    }
}

private fun MAIN.upToDate(current: HubVersion, status: UpdateStatus, age: String?) {
    p("evidence") {
        if (age != null) +"Version ${current.name} is the newest one. The hub checked $age."
        else +"The hub has not checked for a new version yet."
    }
    status.message?.let { notice(it) }
    if (status.couldNotLook) {
        notice("The hub could not reach GitHub to look for a new version. It tries again later.")
    }
    form(action = DashboardUpdate.LOOK, method = FormMethod.post) {
        // Quiet, because nothing is left to do.
        button(type = ButtonType.submit, classes = "secondary") {
            attributes["data-busy"] = "Looking…"
            +(if (age == null) "Check now" else "Check again")
        }
    }
}
