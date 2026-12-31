package dev.sebastiano.headroom.hub.server

import kotlin.time.Duration
import kotlinx.html.ButtonType
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.InputType
import kotlinx.html.a
import kotlinx.html.button
import kotlinx.html.details
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h3
import kotlinx.html.input
import kotlinx.html.li
import kotlinx.html.p
import kotlinx.html.summary
import kotlinx.html.ul

/** Asks the user, on the first page, to look at the resets of the accounts that were moved. */
internal fun FlowContent.checkResetsNews(accounts: List<HubAccount>) {
    val count = accounts.count { it.canCheckResets }
    if (count == 0) return
    div("notice task") {
        div {
            p("name") {
                +(if (count == 1) "You moved an account to this hub"
                else "You moved $count accounts to this hub")
            }
            p {
                +(if (count == 1) "Check its spare resets, so that the hub can use them by itself."
                else "Check their spare resets, so that the hub can use them by itself.")
            }
        }
        a(href = DashboardAccounts.CHECK, classes = "button primary") { +"Check now" }
    }
}

/**
 * All moved accounts with their resets, and one answer for them all.
 *
 * @param age how long ago a time in milliseconds since 1970 was, or less than zero.
 */
internal fun HTML.checkResetsPage(accounts: List<HubAccount>, age: (Long) -> Duration) =
    page("Check the spare resets", signedIn = true) {
        h1 { +"Check the spare resets" }
        p("evidence") {
            +"A device may have used one of these just before you moved its account. If you see "
            +"one that you used already, wait until it is gone from this list."
        }
        val (holding, empty) =
            accounts.partition { it.state.snapshot?.resets.heldPools.isNotEmpty() }
        if (holding.isNotEmpty()) {
            ul("devices accounts after") { holding.forEach { li { resets(it, age) } } }
        }
        if (empty.isNotEmpty()) withoutResets(empty)
        form(action = DashboardAccounts.CHECKED, method = FormMethod.post) {
            accounts.forEach {
                input(type = InputType.hidden, name = "id") { value = it.state.account.id }
            }
            div("buttons") {
                button(type = ButtonType.submit, classes = "primary") { +"Confirm the list" }
                a(href = "/", classes = "button secondary") { +"Not now" }
            }
        }
        p("after hint") {
            +"Until you confirm, the hub uses no spare reset of these accounts by itself. You can "
            +"still use them yourself."
        }
    }

private fun FlowContent.resets(account: HubAccount, age: (Long) -> Duration) {
    val label = account.state.account.label
    div {
        h3 { +account.name }
        if (label != account.name) p("hint") { +label }
    }
    val pools = account.state.snapshot?.resets.heldPools
    ul("limits") { pools.forEach { li { pool(it, age) } } }
}

/** There is nothing to check about these, so they are one line until the user opens it. */
private fun FlowContent.withoutResets(accounts: List<HubAccount>) = details {
    summary {
        +(if (accounts.size == 1) "1 account without spare resets"
        else "${accounts.size} accounts without spare resets")
    }
    ul {
        accounts.forEach {
            val label = it.state.account.label
            li { +(if (label == it.name) label else "${it.name} ($label)") }
        }
    }
}
