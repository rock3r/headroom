package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.Provider
import io.ktor.http.HttpStatusCode
import io.ktor.http.Parameters
import io.ktor.server.application.ApplicationCall
import io.ktor.server.routing.Route
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import kotlin.time.Clock
import kotlin.time.Duration.Companion.milliseconds

/** The part of the dashboard that adds accounts, signs in to them again, and removes them. */
internal class DashboardAccounts(
    private val access: DashboardAccess,
    private val guard: DashboardGuard,
    private val accounts: HubAccounts,
    private val signIns: ProviderSignIns,
    private val clock: Clock,
) {
    fun install(route: Route) {
        with(route) {
            get(ADD) { guard.signedIn(call) { call.page { chooseProviderPage() } } }
            get(SIGN_IN) { guard.signedIn(call) { call.showStep() } }
            // The page asks this again and again, and loads itself again when the answer changes.
            get("$SIGN_IN/state") { guard.signedIn(call) { call.state(call.signIn().stepKey) } }
            get(REMOVE) {
                guard.signedIn(call) {
                    val id = call.request.queryParameters["id"]
                    val (same, others) = accounts.list().partition { it.state.account.id == id }
                    val account = same.singleOrNull()
                    if (account == null) call.goTo()
                    else call.page { removeAccountPage(account, others) }
                }
            }
            listOf("$SIGN_IN/cancel", "$SIGN_IN/answer", SURE, CHECKED).forEach { path ->
                get(path) { guard.signedIn(call) { call.goTo() } }
            }
            post(ADD) { guard.signedInForm(call) { call.start(it) } }
            post(SIGN_IN) { guard.signedInForm(call) { call.submit(it) } }
            post("$SIGN_IN/answer") { guard.signedInForm(call) { call.answer(it) } }
            post("$SIGN_IN/cancel") {
                guard.signedInForm(call) {
                    signIns.cancel(call.session().orEmpty())
                    call.goTo()
                }
            }
            post(REMOVE) {
                guard.signedInForm(call) {
                    accounts.remove(it["id"].orEmpty())
                    call.goTo("/?${HomeNotice.AccountRemoved.key}")
                }
            }
            get(CHECK) {
                guard.signedIn(call) {
                    val moved = accounts.list().filter { it.canCheckResets }
                    val now = clock.now().toEpochMilliseconds()
                    if (moved.isEmpty()) call.goTo()
                    else call.page { checkResetsPage(moved) { (now - it).milliseconds } }
                }
            }
            post(CHECKED) {
                guard.signedInForm(call) { form ->
                    // Only those that the page showed. More can have come in the meantime.
                    form.getAll("id").orEmpty().forEach { accounts.confirmResets(it) }
                    call.goTo("/?${HomeNotice.ResetsChecked.key}")
                }
            }
            post(SURE) {
                guard.signedInForm(call) {
                    accounts.setSure(it["id"].orEmpty())
                    call.goTo()
                }
            }
        }
    }

    private suspend fun ApplicationCall.start(form: Parameters) {
        val account = form["id"]?.let { find(it) ?: return goTo() }
        val provider =
            account?.state?.account?.provider
                ?: form["provider"]?.let(Provider::fromId)
                ?: return goTo(ADD)
        val session = session().orEmpty()
        val owner = SignInOwner(session) { access.sessions.isOpen(session) }
        val id = account?.state?.account?.id
        val service = form["service"]?.let(LinkedService::of)
        if (id != null && service?.provider == provider) signIns.startLink(owner, service, id)
        else signIns.start(owner, provider, id)
        goTo(SIGN_IN)
    }

    private suspend fun ApplicationCall.showStep(problem: FieldProblem? = null) {
        val signIn = signIn()
        val step = signIn?.step
        if (step is SignInStep.Done) {
            signIns.cancel(signIn.owner.key)
            val notice = if (step.isNew) HomeNotice.AccountAdded else HomeNotice.SignedInAgain
            return goTo("/?${notice.key}")
        }
        page(if (problem == null) HttpStatusCode.OK else HttpStatusCode.BadRequest) {
            if (signIn == null) signInOverPage()
            else signInStepPage(signIn, signIns.left(signIn), problem)
        }
    }

    private suspend fun ApplicationCall.submit(form: Parameters) {
        val signIn = signIn(form) ?: return goTo(SIGN_IN)
        val text = form[FIELD].orEmpty()
        val problem =
            if (text.isBlank()) "This field is empty."
            else signIns.submit(signIn, text.trim())?.text(signIn)
        if (problem == null) goTo(SIGN_IN) else showStep(FieldProblem(FIELD, problem))
    }

    private suspend fun ApplicationCall.answer(form: Parameters) {
        val signIn = signIn(form)
        val answer =
            when (val same = form["same"]) {
                null -> null
                OTHER -> SignInAnswer.Other(SameAccount.No)
                UNSURE -> SignInAnswer.Other(SameAccount.Unsure)
                else -> SignInAnswer.Same(same)
            }
        if (signIn != null && answer != null) signIns.answer(signIn, answer)
        goTo(SIGN_IN)
    }

    private fun ApplicationCall.signIn(): ProviderSignIn? = signIns.of(session().orEmpty())

    /** Null when the form is from an older sign-in, for example in another tab. */
    private fun ApplicationCall.signIn(form: Parameters): ProviderSignIn? =
        signIn()?.takeIf { it.id == form["sign-in"] }

    private suspend fun find(id: String?): HubAccount? =
        accounts.list().find { it.state.account.id == id }

    companion object {
        const val ADD = "/add-account"
        const val SIGN_IN = "/account-sign-in"
        const val REMOVE = "/remove-account"
        const val SURE = "/account-is-sure"
        const val CHECK = "/check-resets"
        const val CHECKED = "/resets-are-right"
        const val FIELD = "proof"
        const val OTHER = "other"
        const val UNSURE = "unsure"
    }
}

/** Changes exactly when the page of the sign-in must change. */
private val ProviderSignIn?.stepKey: String
    get() = if (this == null) "over" else "$id ${step::class.simpleName}"
