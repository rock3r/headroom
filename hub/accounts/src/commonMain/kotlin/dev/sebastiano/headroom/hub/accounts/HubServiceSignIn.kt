package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.signin.LinkedSignIn
import dev.sebastiano.headroom.signin.ServiceSignInState
import dev.sebastiano.headroom.signin.SignInError
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/**
 * The ZCode or Cursor sign-in of an account on the hub. The hub gives the page and finds out by
 * itself when the user is done there. This asks the hub how it goes.
 *
 * @param returnToApp puts the app in front of the page, when the user is done there.
 * @param isPage whether an address is on the site of the [service].
 * @param read reads the account's numbers again, now that the hub has the sign-in. False when no
 *   new ones came.
 */
public class HubServiceSignIn(
    private val service: LinkedServiceOnHub,
    private val isPage: (String) -> Boolean,
    private val scope: CoroutineScope,
    private val read: suspend (accountId: String) -> Boolean,
    private val returnToApp: () -> Unit = {},
    private val hub: suspend (HubSignInRequest) -> HubAnswer<SignInProgress?>,
) : LinkedSignIn {
    private val mutableState = MutableStateFlow<ServiceSignInState>(ServiceSignInState.Idle)
    override val state: StateFlow<ServiceSignInState> = mutableState.asStateFlow()

    private var accountId: String? = null
    private var job: Job? = null

    /** The sign-in on the hub, while it is not over. */
    private var openId: String? = null

    /** The account whose sign-in the hub has, but whose new numbers did not come. */
    private var unreadId: String? = null

    override fun start(accountId: String) {
        val now = state.value
        val isSame = accountId == this.accountId
        val isBusy = now is ServiceSignInState.Starting || now is ServiceSignInState.Reading
        if (isSame && isBusy) return
        if (isSame && now is ServiceSignInState.Waiting) {
            mutableState.value = now.copy(opened = now.opened + 1)
            return
        }
        val isSignedIn = accountId == unreadId
        cancel()
        this.accountId = accountId
        mutableState.value =
            if (isSignedIn) ServiceSignInState.Reading(accountId)
            else ServiceSignInState.Starting(accountId)
        job = scope.launch {
            mutableState.value =
                try {
                    if (!isSignedIn) signIn(accountId)
                    readNumbers(accountId)
                    ServiceSignInState.Done(accountId)
                } catch (stopped: Stopped) {
                    endOnHub()
                    ServiceSignInState.Failed(accountId, stopped.error, stopped.otherAccount)
                }
        }
    }

    override fun cancel() {
        job?.cancel()
        job = null
        accountId = null
        unreadId = null
        endOnHub()
        mutableState.value = ServiceSignInState.Idle
    }

    private suspend fun signIn(accountId: String) {
        val request = SignInRequest(service.provider.id, accountId, link = service.link)
        var now =
            ask(HubSignInRequest.Start(request), tries = 1) ?: throw Stopped(SignInError.Unknown)
        openId = now.id
        while (now.stage != SignInStage.Done) {
            when (now.stage) {
                SignInStage.Code -> show(accountId, now.url.orEmpty())
                SignInStage.Working -> Unit
                SignInStage.Failed -> throw Stopped(now.problem.toError(), now.accountName)
                else -> throw Stopped(SignInError.Unknown)
            }
            delay(pause)
            now = ask(HubSignInRequest.Look(now.id), TRIES) ?: throw Stopped(SignInError.Expired)
        }
        openId = null
        returnToApp()
    }

    private suspend fun readNumbers(accountId: String) {
        mutableState.value = ServiceSignInState.Reading(accountId)
        if (read(accountId)) return
        unreadId = accountId
        throw Stopped(SignInError.NotRead)
    }

    private fun show(accountId: String, url: String) {
        if (state.value is ServiceSignInState.Waiting) return
        if (!isPage(url)) throw Stopped(SignInError.UnsafePage)
        mutableState.value = ServiceSignInState.Waiting(accountId, url)
    }

    /** What the hub says, or null when it does not have this sign-in. */
    private suspend fun ask(request: HubSignInRequest, tries: Int): SignInProgress? {
        repeat(tries) { count ->
            if (count > 0) delay(pause)
            when (val answer = hub(request)) {
                is HubAnswer.Ok -> return answer.value
                HubAnswer.Unreachable -> Unit
                else -> throw Stopped(SignInError.HubAway)
            }
        }
        throw Stopped(SignInError.HubAway)
    }

    private fun endOnHub() {
        val open = openId ?: return
        openId = null
        scope.launch { hub(HubSignInRequest.End(open)) }
    }

    private class Stopped(val error: SignInError, val otherAccount: String? = null) :
        Exception(error.name)

    private companion object {
        /** The network can be away for a moment while the user is in the browser. */
        const val TRIES = 15
        val pause = 2.seconds
    }
}
