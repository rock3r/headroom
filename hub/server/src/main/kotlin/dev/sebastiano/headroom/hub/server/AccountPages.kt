package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaSnapshot
import java.util.Locale
import kotlin.time.Duration
import kotlin.time.Instant
import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.InputType
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.h3
import kotlinx.html.input
import kotlinx.html.li
import kotlinx.html.p
import kotlinx.html.progress
import kotlinx.html.section
import kotlinx.html.span
import kotlinx.html.ul

/** @param age how long ago a time in milliseconds since 1970 was, or less than zero. */
internal fun FlowContent.accountsSection(accounts: List<HubAccount>, age: (Long) -> Duration) =
    section {
        if (accounts.isEmpty()) {
            p { +"The hub keeps the sign-in and refreshes the limits for all your devices." }
            addAccountLink("primary")
        } else {
            div("heading") {
                h2 { +"Accounts" }
                addAccountLink("secondary")
            }
            ul("devices accounts") { accounts.forEach { li { account(it, age) } } }
        }
    }

private fun FlowContent.addAccountLink(look: String) =
    a(href = DashboardAccounts.ADD, classes = "button $look") { +"Add account" }

private fun FlowContent.account(account: HubAccount, age: (Long) -> Duration) {
    val state = account.state
    val id = state.account.id
    val snapshot = state.snapshot
    div("title") {
        div {
            h3 { +account.name }
            p("hint") {
                val details = listOfNotNull(state.account.label, snapshot?.planLabel)
                +details.filter { it != account.name }.joinToString(", ")
            }
        }
        a(href = "${DashboardAccounts.REMOVE}?id=$id", classes = "button quiet") {
            attributes["aria-label"] = "Remove ${account.name}, ${state.account.label}"
            +"Remove"
        }
    }
    account.problem?.let { problem ->
        div {
            p("problem") { +problem }
            if (state.isSignInExpired) {
                val text =
                    if (state.account.provider.usesApiKey) "Enter a new key" else "Sign in again"
                postButton(DashboardAccounts.ADD, text, "primary", id)
            }
        }
    }
    if (account.isUnsure) {
        div {
            p("hint") {
                +"The hub may have this account twice, so it uses no spare resets for it. "
                +"If it is the same account, remove one of the two."
            }
            postButton(DashboardAccounts.SURE, "It is another account", "secondary", id)
        }
    }
    if (snapshot == null) {
        if (state.lastError == null) p("hint") { +"Getting the limits…" }
        return
    }
    limits(snapshot, age)
    p("hint") {
        +"Updated "
        span {
            attributes["data-seen"] = id
            +agoText(age(snapshot.fetchedAt.toEpochMilliseconds()).inWholeSeconds)
        }
    }
    account.linkOffer?.let { offer ->
        div {
            p("hint") { +offer.reason }
            val fields = linkFields(id, offer.service)
            val text = "Sign in to ${offer.service.displayName}"
            postButton(DashboardAccounts.ADD, text, "secondary", fields)
        }
    }
}

private fun FlowContent.limits(snapshot: QuotaSnapshot, age: (Long) -> Duration) {
    val windows = snapshot.windows.filterNot { it.isInformational }
    val balance = snapshot.balance
    // Without the other sign-in, the hub does not know them, and the card offers that sign-in.
    val resets = snapshot.resets?.takeUnless { it.requiresSignIn }
    if (windows.isEmpty() && balance == null && resets == null) return
    ul("limits") {
        windows.forEach { window ->
            li {
                val percent = window.remainingPercent.toInt()
                div("limit") {
                    span { +listOfNotNull(window.group, window.label).joinToString(", ") }
                    span("left") { +if (window.isUnlimited) "No limit" else "$percent% left" }
                }
                if (!window.isUnlimited) {
                    progress(if (percent < FEW_PERCENT) "late" else null) {
                        max = "100"
                        value = percent.toString()
                        // The text beside it says the same.
                        attributes["aria-hidden"] = "true"
                    }
                    window.resetsAt?.let { p("hint") { +resetText(it, age) } }
                }
            }
        }
        balance?.let {
            li {
                div("limit") {
                    span { +"Balance" }
                    span("left") { +"${String.format(Locale.ROOT, "%.2f", it.amount)} ${it.unit}" }
                }
            }
        }
        resets?.let { li { spareResets(it, snapshot.resetsReadFailed, age) } }
    }
}

private fun resetText(at: Instant, age: (Long) -> Duration): String =
    timeLeft(at, age)?.let { "Resets in $it" } ?: "Resets now"

/** How long it is until [at], or null when that is less than a minute. */
internal fun timeLeft(at: Instant, age: (Long) -> Duration): String? {
    // [age] ends at zero, so this asks how much later than 1970 the time is than now.
    val left = at.toEpochMilliseconds() - age(0).inWholeMilliseconds
    val minutes = left / MINUTE_MILLIS
    val (count, unit) =
        when {
            minutes < 1 -> return null
            minutes < HOUR -> minutes to "minute"
            minutes < 2 * DAY -> minutes / HOUR to "hour"
            else -> minutes / DAY to "day"
        }
    return "$count $unit${if (count == 1L) "" else "s"}"
}

internal fun HTML.chooseProviderPage() =
    page("Add an account", signedIn = true) {
        h1 { +"Add an account" }
        p("evidence") { +"Which subscription do you want to add?" }
        ul("devices after") {
            Provider.entries.forEach { provider ->
                li {
                    div {
                        h3 { +provider.displayName }
                        p("hint") { +howToSignIn(provider) }
                    }
                    form(action = DashboardAccounts.ADD, method = FormMethod.post) {
                        input(type = InputType.hidden, name = "provider") { value = provider.id }
                        button(type = ButtonType.submit, classes = "secondary") {
                            attributes["aria-label"] = "Add ${provider.displayName}"
                            +"Add"
                        }
                    }
                }
            }
        }
        p("after") { a(href = "/") { +"Back to the dashboard" } }
    }

private fun howToSignIn(provider: Provider): String =
    when (provider) {
        Provider.Claude -> "Sign in at Claude, then paste a code here"
        Provider.Codex,
        Provider.JetBrains -> "Sign in, then paste the address of a page here"
        Provider.ZAi,
        Provider.OpenCodeGo -> "Paste an API key"
        Provider.Copilot,
        Provider.Grok,
        Provider.Kimi,
        Provider.Muse -> "Type a short code on a web page"
    }

internal fun HTML.removeAccountPage(account: HubAccount, others: List<HubAccount>) =
    page("Remove ${account.name}", signedIn = true, narrow = true) {
        val label = account.state.account.label
        h1 { +"Remove ${account.name}?" }
        if (label != account.name) p("name") { +label }
        others.find { it.looksLike(account) }?.let { p { +whichOne(account, it) } }
        p("after") {
            +"The hub deletes its sign-in and its history, for all your devices. "
            +"You cannot undo this. "
            +"Your subscription does not change."
        }
        div("buttons") {
            postButton(DashboardAccounts.REMOVE, "Remove", "danger", account.state.account.id)
            a(href = "/", classes = "button secondary") { +"Cancel" }
        }
    }

private fun HubAccount.looksLike(other: HubAccount): Boolean =
    name == other.name && state.account.label == other.state.account.label

/** Which of two accounts with the same name the user is about to remove. */
private fun whichOne(account: HubAccount, twin: HubAccount): String {
    val which =
        when {
            account.isUnsure == twin.isUnsure -> ""
            account.isUnsure -> " This is the one that you were unsure about."
            else -> " It is not the one that you were unsure about."
        }
    return "The hub has another account with this name.$which"
}

/** Below this, a bar is red. */
private const val FEW_PERCENT = 10
private const val MINUTE_MILLIS = 60_000
private const val HOUR = 60
private const val DAY = 24 * HOUR
