package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.model.Provider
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
 * @param isPage whether an address is on the site of the [service].
 * @param read reads the account's numbers again, now that the hub has the sign-in. False when no
 *   new ones came.
 */
internal class HubServiceSignIn(
    private val service: LinkedServiceOnHub,
    private val isPage: (String) -> Boolean,
    private val scope: CoroutineScope,
    private val read: suspend (accountId: String) -> Boolean,
    private val hub: suspend (HubSignInRequest) -> HubAnswer<SignInProgress?>,
) {
    private val mutableState = MutableStateFlow<ServiceSignInUi>(ServiceSignInUi.Idle)
    val state: StateFlow<ServiceSignInUi> = mutableState.asStateFlow()

    private var accountId: String? = null
    private var job: Job? = null

    /** The sign-in on the hub, while it is not over. */
    private var openId: String? = null

    /** The account whose sign-in the hub has, but whose new numbers did not come. */
    private var unreadId: String? = null

    /** Starts the sign-in of an account, or opens its page again. */
    fun start(accountId: String) {
        val now = state.value
        val isSame = accountId == this.accountId
        val isBusy = now is ServiceSignInUi.Starting || now is ServiceSignInUi.Reading
        if (isSame && isBusy) return
        if (isSame && now is ServiceSignInUi.Waiting) {
            mutableState.value = now.copy(opened = now.opened + 1)
            return
        }
        val isSignedIn = accountId == unreadId
        cancel()
        this.accountId = accountId
        mutableState.value = if (isSignedIn) ServiceSignInUi.Reading else ServiceSignInUi.Starting
        job = scope.launch {
            mutableState.value =
                try {
                    if (!isSignedIn) signIn(accountId)
                    readNumbers(accountId)
                    ServiceSignInUi.Done
                } catch (stopped: Stopped) {
                    endOnHub()
                    ServiceSignInUi.Failed(stopped.error, stopped.otherAccount)
                }
        }
    }

    fun cancel() {
        job?.cancel()
        job = null
        accountId = null
        unreadId = null
        endOnHub()
        mutableState.value = ServiceSignInUi.Idle
    }

    private suspend fun signIn(accountId: String) {
        val request = SignInRequest(service.provider.id, accountId, link = service.link)
        var now = ask(HubSignInRequest.Start(request), tries = 1) ?: throw Stopped("unknown")
        openId = now.id
        while (now.stage != SignInStage.Done) {
            when (now.stage) {
                SignInStage.Code -> show(now.url.orEmpty())
                SignInStage.Working -> Unit
                SignInStage.Failed -> throw Stopped(now.problem.toError(), now.accountName)
                else -> throw Stopped("unknown")
            }
            delay(pause)
            now = ask(HubSignInRequest.Look(now.id), TRIES) ?: throw Stopped("expired")
        }
        openId = null
    }

    private suspend fun readNumbers(accountId: String) {
        mutableState.value = ServiceSignInUi.Reading
        if (read(accountId)) return
        unreadId = accountId
        throw Stopped("notRead")
    }

    private fun show(url: String) {
        if (state.value is ServiceSignInUi.Waiting) return
        if (!isPage(url)) throw Stopped("unsafePage")
        mutableState.value = ServiceSignInUi.Waiting(url, opened = 1)
    }

    /** What the hub says, or null when it does not have this sign-in. */
    private suspend fun ask(request: HubSignInRequest, tries: Int): SignInProgress? {
        repeat(tries) { count ->
            if (count > 0) delay(pause)
            when (val answer = hub(request)) {
                is HubAnswer.Ok -> return answer.value
                HubAnswer.Unreachable -> Unit
                else -> throw Stopped("hub")
            }
        }
        throw Stopped("hub")
    }

    private fun endOnHub() {
        val open = openId ?: return
        openId = null
        scope.launch { hub(HubSignInRequest.End(open)) }
    }

    /** @property error as in [ServiceSignInUi.Failed]. */
    private class Stopped(val error: String, val otherAccount: String? = null) : Exception(error)

    private companion object {
        /** The network can be away for a moment while the user is in the browser. */
        const val TRIES = 15
        val pause = 2.seconds
    }
}

/**
 * A second sign-in that the hub can make for an account of [provider].
 *
 * @property link its name in a [SignInRequest].
 * @property capability what the account can do on a hub that offers it.
 */
internal enum class LinkedServiceOnHub(
    val provider: Provider,
    val link: String,
    val capability: String,
) {
    ZCode(Provider.ZAi, SignInRequest.ZCODE, LiveCapability.LINK_ZCODE),
    Cursor(Provider.Grok, SignInRequest.CURSOR, LiveCapability.LINK_CURSOR);

    companion object {
        fun of(provider: Provider): LinkedServiceOnHub? = entries.find { it.provider == provider }
    }
}
