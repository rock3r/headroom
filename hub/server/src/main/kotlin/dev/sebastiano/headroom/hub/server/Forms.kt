package dev.sebastiano.headroom.hub.server

import kotlinx.html.ButtonType
import kotlinx.html.FORM
import kotlinx.html.FlowContent
import kotlinx.html.INPUT
import kotlinx.html.InputType
import kotlinx.html.button
import kotlinx.html.div
import kotlinx.html.id
import kotlinx.html.input
import kotlinx.html.label
import kotlinx.html.span

/**
 * One field with one line under it, for a hint or for a problem. The line is always there, so
 * nothing moves when its text changes. It is a password field, unless [configure] says otherwise.
 */
internal fun FORM.field(
    id: String,
    text: String,
    problem: FieldProblem?,
    hint: String = "",
    configure: INPUT.() -> Unit,
) {
    val own = problem?.takeIf { it.field == id }
    div(if (id == "code") "field code" else "field") {
        label {
            htmlFor = id
            +text
        }
        div("box") {
            input(type = InputType.password, name = id) {
                this.id = id
                configure()
                if (own != null) {
                    autoFocus = true
                    attributes["aria-invalid"] = "true"
                }
                attributes["aria-describedby"] = "$id-help"
            }
        }
        div(if (own != null) "help problem" else "help") {
            this.id = "$id-help"
            // The script brings the hint back when the user corrects the field.
            attributes["data-hint"] = hint
            attributes["aria-live"] = "polite"
            +(own?.text ?: hint)
            own?.waitSeconds?.let { seconds ->
                span {
                    attributes["data-wait"] = seconds.toString()
                    +" Try again in ${waitText(seconds)}."
                }
            }
        }
    }
}

internal fun FORM.submit(text: String, busy: String) =
    button(type = ButtonType.submit, classes = "primary") {
        attributes["data-busy"] = busy
        +text
    }

/** Text to use somewhere else, with a button that copies it. */
internal fun FlowContent.copyField(id: String, text: String, copied: String) =
    div("field code") {
        label {
            htmlFor = id
            +text
        }
        div("box") {
            input(type = InputType.text) {
                this.id = id
                readonly = true
                attributes["spellcheck"] = "false"
                value = copied
            }
            copyButton(copied, text)
        }
    }

/** The script turns it on. It is there from the start, so the page does not move. */
internal fun FlowContent.copyButton(copied: String, what: String) =
    button(type = ButtonType.button, classes = "inside copy") {
        disabled = true
        attributes["data-copy"] = copied
        attributes["aria-label"] = "Copy: $what"
        +"Copy"
    }

private fun waitText(seconds: Long): String =
    when {
        seconds > SHOW_MINUTES_AFTER -> "${(seconds + SECONDS - 1) / SECONDS} minutes"
        seconds == 1L -> "1 second"
        else -> "$seconds seconds"
    }

private const val SHOW_MINUTES_AFTER = 90
private const val SECONDS = 60
