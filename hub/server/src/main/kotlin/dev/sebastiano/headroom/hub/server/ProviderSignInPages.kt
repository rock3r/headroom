package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.SignInProblem
import kotlin.time.Duration
import kotlinx.html.FlowContent
import kotlinx.html.FormMethod
import kotlinx.html.HTML
import kotlinx.html.InputType
import kotlinx.html.MAIN
import kotlinx.html.a
import kotlinx.html.div
import kotlinx.html.form
import kotlinx.html.h1
import kotlinx.html.input
import kotlinx.html.li
import kotlinx.html.ol
import kotlinx.html.p

/** Every step of one sign-in has the same address, so the browser's Back button leaves it. */
internal fun HTML.signInStepPage(
    signIn: ProviderSignIn,
    left: Duration,
    problem: FieldProblem?,
) {
    val name = signIn.name
    val step = signIn.step
    val heading =
        when (step) {
            is SignInStep.Compare -> "Is this another account?"
            is SignInStep.Failed ->
                if (signIn.accountId == null) "The account was not added"
                else "The sign-in was not saved"
            is SignInStep.EnterKey -> "Add an API key for $name"
            else -> "Sign in to $name"
        }
    page(heading, narrow = true, signedIn = true, hasProblem = problem != null) {
        h1 { +heading }
        when (step) {
            is SignInStep.BringBack -> bringBack(signIn, step, problem)
            is SignInStep.TypeCode -> typeCode(signIn, step)
            is SignInStep.EnterKey -> enterKey(signIn, problem)
            is SignInStep.Compare -> compare(signIn, step)
            is SignInStep.Failed -> failed(signIn, step)
            is SignInStep.Working,
            is SignInStep.Done -> watchStep(signIn, "The hub finishes the sign-in")
        }
        if (step is SignInStep.Failed) return@page
        div("status") {
            p("hint") {
                +"You have "
                minutes(left)
                +" to finish this."
            }
            timeBar(left)
            postButton("${DashboardAccounts.SIGN_IN}/cancel", "Cancel", "secondary")
        }
    }
}

private fun MAIN.bringBack(
    signIn: ProviderSignIn,
    step: SignInStep.BringBack,
    problem: FieldProblem?,
) {
    val name = signIn.name
    ol("steps") {
        li {
            p { +"Open $name in a new tab and sign in there." }
            a(href = step.url, target = "_blank", classes = "button primary") {
                rel = "noreferrer"
                +"Open $name"
            }
        }
        li {
            p {
                if (step.showsCode) +"$name shows a code. Copy all of it."
                else {
                    +"At the end, your browser says that it cannot open a page. "
                    +"That is right. Copy the whole address of that page."
                }
            }
        }
        li {
            val label = if (step.showsCode) "Code from $name" else "Address of that page"
            val hint = if (step.showsCode) "It has a # in it." else "It starts with http://."
            proofForm(signIn, label, hint, problem, isSecret = false)
        }
    }
}

private fun MAIN.typeCode(signIn: ProviderSignIn, step: SignInStep.TypeCode) {
    val name = signIn.name
    if (step.code.isEmpty()) {
        p { +"Open the sign-in page and sign in there. This page then goes on by itself." }
    } else {
        p {
            +"Open the sign-in page. "
            +"Check that it shows this code, or type the code there."
        }
        p("number text") { +step.code }
    }
    div("buttons") {
        a(href = step.url, target = "_blank", classes = "button primary") {
            rel = "noreferrer"
            +"Open sign-in page"
        }
    }
    watchStep(signIn, "Waiting for $name")
}

private fun MAIN.enterKey(signIn: ProviderSignIn, problem: FieldProblem?) {
    p { +"The hub tests the key first. Then it keeps it encrypted, and never shows it again." }
    proofForm(signIn, "API key", "", problem, isSecret = true)
}

private fun FlowContent.proofForm(
    signIn: ProviderSignIn,
    label: String,
    hint: String,
    problem: FieldProblem?,
    isSecret: Boolean,
) =
    form(action = DashboardAccounts.SIGN_IN, method = FormMethod.post) {
        input(type = InputType.hidden, name = "sign-in") { value = signIn.id }
        field(DashboardAccounts.FIELD, label, problem, hint) {
            if (!isSecret) type = InputType.text
            required = true
            attributes["autocomplete"] = "off"
            attributes["autocapitalize"] = "none"
            attributes["spellcheck"] = "false"
        }
        submit(if (signIn.accountId == null) "Add account" else "Sign in", "Signing in…")
    }

private fun MAIN.compare(signIn: ProviderSignIn, step: SignInStep.Compare) {
    val name = signIn.name
    p {
        if (signIn.provider.usesApiKey) +"Two $name keys can belong to one subscription. "
        else +"$name does not say which account this is. "
        +"The hub must not have one subscription twice."
    }
    div("answers") {
        // None of them stands out, because a wrong answer can cost the user a reset.
        fun answer(text: String, value: String) =
            postButton(
                "${DashboardAccounts.SIGN_IN}/answer",
                text,
                "secondary",
                mapOf("sign-in" to signIn.id, "same" to value),
            )
        answer("It is another account", DashboardAccounts.OTHER)
        step.accounts.forEach { answer("It is the same as ${it.name}", it.id) }
        answer("I am not sure", DashboardAccounts.UNSURE)
    }
    p("hint") {
        +"If you are not sure, the hub shows the account, but uses no spare resets for it."
    }
}

private fun MAIN.failed(signIn: ProviderSignIn, step: SignInStep.Failed) {
    p { +step.trouble.text(signIn) }
    div("buttons") {
        val again =
            signIn.accountId?.let { linkFields(it, signIn.service) }
                ?: mapOf("provider" to signIn.provider.id)
        postButton(DashboardAccounts.ADD, "Start again", "primary", again)
        a(href = "/", classes = "button secondary") { +"Back" }
    }
}

/** The form that starts a new sign-in of an account, or a second one at a [service]. */
internal fun linkFields(accountId: String, service: LinkedService?): Map<String, String> =
    if (service == null) mapOf("id" to accountId)
    else mapOf("id" to accountId, "service" to service.key)

/** What went wrong in this [signIn], for a page. */
internal fun SignInTrouble.text(signIn: ProviderSignIn): String {
    val name = signIn.name
    return when (problem) {
        SignInProblem.WrongText ->
            "This is not from the page that you opened here. Copy all of the text again."
        SignInProblem.NotAKey -> "An API key cannot contain spaces."
        SignInProblem.KeyRefused -> "$name refused this key."
        SignInProblem.NoQuota -> "$name did not give the limits for this key."
        SignInProblem.Network -> "The hub cannot reach $name. Try again."
        SignInProblem.TooLate -> "Nobody finished the sign-in at $name in time."
        SignInProblem.Denied -> "$name did not allow the sign-in."
        SignInProblem.UnsafePage -> "$name sent an address that is not safe."
        SignInProblem.OtherAccount ->
            if (otherAccount == null) "This is another $name account. Sign in to the right one."
            else if (signIn.service != null)
                "The hub uses this $name account for another account already: $otherAccount."
            else "This is the account $otherAccount, which the hub has already."
        SignInProblem.Gone -> "It took too long, or the account was removed."
        SignInProblem.NotSaved -> "The hub could not save it. Check the disk of its computer."
        SignInProblem.Refused,
        SignInProblem.Unknown -> "$name did not accept the sign-in. Start again."
    }
}

private fun FlowContent.watchStep(signIn: ProviderSignIn, text: String) =
    watch(
        "${DashboardAccounts.SIGN_IN}/state",
        "${signIn.id} ${signIn.step::class.simpleName}",
        text,
    )

internal fun HTML.signInOverPage() =
    page("This sign-in has ended", signedIn = true, narrow = true) {
        h1 { +"This sign-in has ended" }
        p { +"It took too long, or you started another one. The hub saved nothing." }
        div("buttons") {
            a(href = DashboardAccounts.ADD, classes = "button primary") { +"Add an account" }
            a(href = "/", classes = "button secondary") { +"Back" }
        }
    }
