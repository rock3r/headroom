package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.SettingsChange
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlinx.html.DIV
import kotlinx.html.FORM
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.InputType
import kotlinx.html.MAIN
import kotlinx.html.a
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.h2
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.option
import kotlinx.html.p
import kotlinx.html.section
import kotlinx.html.select

/** The page with what the owner sets for all accounts. The apps show and change the same. */
internal class DashboardSettings(
    private val guard: DashboardGuard,
    private val settings: HubSettings,
    private val outside: HubOutside,
) {
    fun install(route: Route) {
        with(route) {
            get(PATH) {
                guard.signedIn(call) {
                    call.page { settingsPage(settings.values.value, outside.access?.host) }
                }
            }
            post(PATH) { guard.signedInForm(call) { call.save(it) } }
        }
    }

    private suspend fun ApplicationCall.save(form: Parameters) {
        val sync = form[SYNC]?.toIntOrNull()
        val resets = form[RESETS]?.toIntOrNull()
        // A browser sends nothing for a box without its mark, so the other two must be there.
        val isSaved =
            sync != null &&
                resets != null &&
                settings.change(SettingsChange(sync, form[HISTORY] != null, resets))
        goTo(if (isSaved) "/?${HomeNotice.SettingsSaved.key}" else PATH)
    }

    companion object {
        const val PATH = "/settings"
        const val SYNC = "sync"
        const val RESETS = "resets"
        const val HISTORY = "history"
    }
}

/** @param publicName the name of the hub on the internet, or null when it has none. */
private fun HTML.settingsPage(settings: LiveSettings, publicName: String?) =
    page("Settings", signedIn = true, narrow = true, path = DashboardSettings.PATH) {
        h1 { +"Settings" }
        p("evidence") { +"These settings apply to all accounts and devices on this hub." }
        form(action = DashboardSettings.PATH, method = FormMethod.post, classes = "settings") {
            choice(
                DashboardSettings.RESETS,
                "Use spare resets before they expire",
                HubSettings.resetChoices.associateWith {
                    when (it) {
                        0 -> "Never"
                        HOUR -> "1 hour before"
                        else -> "$it minutes before"
                    }
                },
                settings.useResetsMinutes,
            ) {
                p("hint") {
                    +"The hub uses a spare reset that is about to expire, if it helps. "
                    +"First turn this off in each Headroom app that is not connected to this hub. "
                    +"If both use a spare reset, you lose one."
                }
                p("hint") {
                    +"Z.AI does not let the hub choose which spare reset it uses. "
                    +"If you use one in ZCode at the same moment, the hub could use the next one."
                }
            }
            choice(
                DashboardSettings.SYNC,
                "Refresh limits",
                HubSettings.syncChoices.associateWith {
                    if (it == 0) "Only when I ask" else "Every ${minutesText(it)}"
                },
                settings.syncMinutes,
            )
            div {
                label("check") {
                    input(type = InputType.checkBox, name = DashboardSettings.HISTORY) {
                        checked = settings.keepLongHistory
                    }
                    +"Keep a year of history"
                }
                p("hint") {
                    +"Without this, the hub deletes usage that is older than 60 days."
                }
            }
            div("buttons") {
                this@form.submit("Save", "Saving…")
                a(href = "/", classes = "button secondary") { +"Cancel" }
            }
        }
        awayFromHome(publicName)
    }

private fun MAIN.awayFromHome(publicName: String?) = section {
    h2 { +"Away from home" }
    p("evidence") {
        if (publicName == null) +"Off. Your devices reach this hub only at home."
        else +"On. Your devices use $publicName when they are not at home."
    }
    a(href = DashboardOutside.PATH, classes = "button secondary") {
        +(if (publicName == null) "Set up" else "Change or turn off")
    }
}

private fun FORM.choice(
    name: String,
    text: String,
    choices: Map<Int, String>,
    chosen: Int,
    hints: DIV.() -> Unit = {},
) {
    div("field") {
        label {
            htmlFor = name
            +text
        }
        div("box") {
            select {
                id = name
                this.name = name
                choices.forEach { (minutes, label) ->
                    option {
                        value = minutes.toString()
                        selected = minutes == chosen
                        +label
                    }
                }
            }
        }
        hints()
    }
}

private fun minutesText(minutes: Int): String =
    when {
        minutes == HOUR -> "hour"
        minutes % HOUR == 0 -> "${minutes / HOUR} hours"
        else -> "$minutes minutes"
    }

private const val HOUR = 60
