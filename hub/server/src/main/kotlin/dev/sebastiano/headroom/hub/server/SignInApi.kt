package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.hub.protocol.HubSignInPaths
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.SignInAccount
import dev.sebastiano.headroom.hub.protocol.SignInChoice
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInProof
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.model.Provider
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.response.respond
import io.ktor.server.routing.Route
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post

/** Lets a paired device add an account to the hub, or sign in to one again. */
internal class SignInApi(
    private val devices: KnownDevices,
    private val accounts: HubAccounts,
    private val signIns: ProviderSignIns,
) {
    fun install(route: Route) {
        with(route) {
            post(HubSignInPaths.SIGN_INS) {
                call.pairedDevice(devices, LiveCapability.ADD_ACCOUNT) { call.start(it) }
            }
            get(HubSignInPaths.signIn("{id}")) {
                call.withSignIn { json(it.toMessage(problem = null)) }
            }
            delete(HubSignInPaths.signIn("{id}")) {
                call.withSignIn {
                    signIns.cancel(it.owner.key)
                    respond(HttpStatusCode.NoContent)
                }
            }
            post(HubSignInPaths.proof("{id}")) {
                call.withSignIn { signIn ->
                    val proof = receiveJson<SignInProof>()
                    if (proof == null) respond(HttpStatusCode.BadRequest)
                    else json(signIn.toMessage(signIns.submit(signIn, proof.text)))
                }
            }
            post(HubSignInPaths.choice("{id}")) {
                call.withSignIn { signIn ->
                    val choice = receiveJson<SignInChoice>()
                    if (choice == null) return@withSignIn respond(HttpStatusCode.BadRequest)
                    signIns.answer(signIn, choice.toAnswer())
                    json(signIn.toMessage(problem = null))
                }
            }
        }
    }

    private suspend fun ApplicationCall.start(device: DeviceEntity) {
        val request = receiveJson<SignInRequest>()
        val provider = request?.provider?.let(Provider::fromId)
        val account =
            request?.accountId?.let { id -> accounts.list().find { it.state.account.id == id } }
        val service = request?.link?.let(LinkedService::of)
        val isWrongLink =
            request?.link != null && (account == null || service?.provider != provider)
        when {
            provider == null -> respond(HttpStatusCode.BadRequest)
            request.accountId != null && account == null -> respond(HttpStatusCode.NotFound)
            account != null && account.state.account.provider != provider ->
                respond(HttpStatusCode.BadRequest)
            isWrongLink -> respond(HttpStatusCode.BadRequest)
            else ->
                try {
                    val owner =
                        SignInOwner(device.ownerKey) {
                            devices.device(device.id)?.let { it.number == null } == true
                        }
                    val signIn =
                        if (service != null && account != null)
                            signIns.startLink(owner, service, account.state.account.id)
                        else signIns.start(owner, provider, request.accountId, request.port)
                    json(signIn.toMessage(problem = null))
                } catch (_: AuthException.SignInFailed) {
                    // The provider does not send browsers to this port.
                    respond(HttpStatusCode.BadRequest)
                }
        }
    }

    /** Runs [answer] with the sign-in in the path, if this device has started it. */
    private suspend fun ApplicationCall.withSignIn(
        answer: suspend ApplicationCall.(ProviderSignIn) -> Unit,
    ) =
        pairedDevice(devices, LiveCapability.ADD_ACCOUNT) { device ->
            val signIn = signIns.of(device.ownerKey)?.takeIf { it.id == parameters["id"] }
            if (signIn == null) respond(HttpStatusCode.NotFound) else answer(signIn)
        }

    private suspend fun ProviderSignIn.toMessage(problem: SignInTrouble?): SignInProgress {
        val empty =
            SignInProgress(id, SignInStage.Working, signIns.left(this).inWholeSeconds.toInt())
        return when (val now = step) {
            is SignInStep.BringBack ->
                empty.copy(
                    stage = SignInStage.Browser,
                    url = now.url,
                    state = authorization?.state,
                    problem = problem?.problem,
                )
            is SignInStep.TypeCode ->
                empty.copy(
                    stage = SignInStage.Code,
                    url = now.url,
                    code = now.code.ifEmpty { null },
                )
            SignInStep.EnterKey -> empty.copy(stage = SignInStage.Key, problem = problem?.problem)
            SignInStep.Working -> empty
            is SignInStep.Compare ->
                empty.copy(
                    stage = SignInStage.Compare,
                    accounts = now.accounts.map { SignInAccount(it.id, it.name) },
                )
            is SignInStep.Done ->
                empty.copy(
                    stage = SignInStage.Done,
                    accountId = now.accountId,
                    isNew = now.isNew,
                    accountName = nameOf(now.accountId),
                )
            is SignInStep.Failed ->
                empty.copy(
                    stage = SignInStage.Failed,
                    problem = now.trouble.problem,
                    accountName = now.trouble.otherAccount,
                )
        }
    }

    private suspend fun nameOf(accountId: String): String? =
        accounts
            .list()
            .find { it.state.account.id == accountId }
            ?.state
            ?.account
            ?.let {
                it.nickname ?: it.label
            }

    private fun SignInChoice.toAnswer(): SignInAnswer {
        val same = accountId
        return when {
            same != null -> SignInAnswer.Same(same)
            isSure -> SignInAnswer.Other(SameAccount.No)
            else -> SignInAnswer.Other(SameAccount.Unsure)
        }
    }

    /** Not the ID alone, so that it is never the same as a session of the dashboard. */
    private val DeviceEntity.ownerKey: String
        get() = "device $id"
}
