package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.auth.BrowserReceiver
import dev.sebastiano.headroom.auth.BrowserReturn
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInChoice
import dev.sebastiano.headroom.hub.protocol.SignInProblem
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.ApiKeyRejection
import dev.sebastiano.headroom.signin.KnownAccount
import dev.sebastiano.headroom.signin.SignInController
import dev.sebastiano.headroom.signin.SignInError
import dev.sebastiano.headroom.signin.SignInState
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.selects.select
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

/**
 * Signs in to a provider for the hub. The user signs in on this device, and the hub gets the result
 * and keeps the account. Call it from the thread of the [scope].
 *
 * @param hub sends one request to the hub.
 */
public class HubSignIn(
    private val steps: RemoteSignInSteps,
    private val scope: CoroutineScope,
    private val hub: suspend (HubSignInRequest) -> HubAnswer<SignInProgress?>,
) : SignInController {
    private val mutableState = MutableStateFlow<SignInState>(SignInState.Idle)
    override val state: StateFlow<SignInState> = mutableState.asStateFlow()

    private var attempt: Attempt? = null

    /** Some providers have one fixed port, and a stopped sign-in needs a moment to free it. */
    private val oneAtATime = Mutex()

    override fun start(provider: Provider, accountId: String?) {
        stop()
        val new = Attempt(provider, accountId)
        attempt = new
        mutableState.value = SignInState.Starting(provider)
        new.job = scope.launch {
            try {
                oneAtATime.withLock { new.run() }
            } catch (stopped: Stopped) {
                new.fail(stopped.error)
            } catch (_: AuthException) {
                new.fail(SignInError.Unknown)
            }
        }
    }

    override fun submitCode(code: String) {
        submit(code)
    }

    override fun submitApiKey(key: String) {
        submit(key)
    }

    private fun submit(text: String) {
        val isAsked = state.value is SignInState.Browser || state.value is SignInState.ApiKey
        if (isAsked) attempt?.texts?.trySend(text.trim())
    }

    override fun answerSameAccount(accountId: String?, isSure: Boolean) {
        if (state.value is SignInState.SameAccount) {
            attempt?.choices?.trySend(SignInChoice(accountId, isSure))
        }
    }

    override fun retry() {
        attempt?.let { start(it.provider, it.accountId) }
    }

    override fun cancel() {
        stop()
        attempt = null
        mutableState.value = SignInState.Idle
    }

    private fun stop() {
        attempt?.job?.cancel()
        attempt?.endOnHub()
    }

    private inner class Attempt(val provider: Provider, val accountId: String?) {
        val texts = Channel<String>(Channel.CONFLATED)
        val choices = Channel<SignInChoice>(Channel.CONFLATED)
        var job: Job? = null

        /** The sign-in on the hub, while it is not over. */
        private var id: String? = null

        suspend fun run() {
            val receiver = steps.receive(provider)
            try {
                val request = SignInRequest(provider.id, accountId, receiver?.port)
                val answer =
                    hub(HubSignInRequest.Start(request)).orStop()
                        ?: throw Stopped(SignInError.Unknown)
                id = answer.id
                follow(answer, receiver)
            } finally {
                receiver?.close()
            }
        }

        private suspend fun follow(first: SignInProgress, receiver: BrowserReceiver?) {
            var now = first
            while (true) {
                now =
                    when (now.stage) {
                        SignInStage.Browser ->
                            browse(now, receiver ?: throw Stopped(SignInError.Unknown))
                        SignInStage.Code -> waitForCode(now)
                        SignInStage.Key -> askForKey(now)
                        SignInStage.Working -> {
                            showFinishing()
                            delay(pause)
                            look(now)
                        }
                        SignInStage.Compare -> compare(now)
                        SignInStage.Done -> return succeed(now)
                        SignInStage.Failed,
                        SignInStage.Unknown -> throw Stopped(now.problem.toError())
                    }
            }
        }

        /** The browser comes back by itself, or the user pastes the address. */
        private suspend fun browse(
            now: SignInProgress,
            receiver: BrowserReceiver,
        ): SignInProgress = coroutineScope {
            val url = now.url.orEmpty()
            val state = now.state.orEmpty()
            if (!receiver.accepts(url, state)) throw Stopped(SignInError.UnsafePage)
            val back = async {
                try {
                    receiver.awaitReturn(state)
                } catch (_: AuthException.TimedOut) {
                    throw Stopped(SignInError.Expired)
                } catch (_: AuthException.SignInFailed) {
                    throw Stopped(SignInError.Denied)
                }
            }
            var isWrong = false
            var next: SignInProgress? = null
            while (next == null) {
                mutableState.value = SignInState.Browser(provider, url, isWrong)
                val arrival =
                    select<Arrival> {
                        back.onAwait { Arrival.Back(it) }
                        texts.onReceive { Arrival.Pasted(it) }
                    }
                val answer =
                    when (arrival) {
                        is Arrival.Back -> hand(now, arrival.browser)
                        is Arrival.Pasted ->
                            prove(now, arrival.text).also { answer ->
                                if (answer.stage != SignInStage.Browser) back.finish(answer)
                            }
                    }
                isWrong = answer.stage == SignInStage.Browser
                if (!isWrong) next = answer
            }
            next
        }

        /** Tells the hub what the [browser] brought, and then the browser what the hub said. */
        private suspend fun hand(now: SignInProgress, browser: BrowserReturn): SignInProgress =
            browser.use {
                val answer =
                    try {
                        prove(now, browser.address)
                    } catch (stopped: Stopped) {
                        browser.showFailure()
                        throw stopped
                    }
                // The browser comes only once, so there is no other try.
                val isRefused = answer.stage in setOf(SignInStage.Failed, SignInStage.Browser)
                if (isRefused) browser.showFailure() else browser.sendToApp()
                if (answer.stage == SignInStage.Browser) throw Stopped(SignInError.Unknown)
                answer
            }

        private suspend fun waitForCode(first: SignInProgress): SignInProgress {
            val url = first.url.orEmpty()
            if (!steps.isCodePage(provider, url)) throw Stopped(SignInError.UnsafePage)
            mutableState.value = SignInState.DeviceCode(provider, first.code.orEmpty(), url)
            var now = first
            while (now.stage == SignInStage.Code) {
                delay(pause)
                now = look(now)
            }
            // The page of the code does not lead back to the app.
            if (now.stage != SignInStage.Failed) steps.bringAppToFront()
            return now
        }

        private suspend fun askForKey(now: SignInProgress): SignInProgress {
            val rejection =
                when (now.problem) {
                    null -> null
                    SignInProblem.KeyRefused -> ApiKeyRejection.Unauthorized
                    SignInProblem.NoQuota -> ApiKeyRejection.NoQuota
                    else -> ApiKeyRejection.Malformed
                }
            mutableState.value = SignInState.ApiKey(provider, rejection != null, rejection)
            return prove(now, texts.receive())
        }

        private suspend fun compare(now: SignInProgress): SignInProgress {
            mutableState.value =
                SignInState.SameAccount(
                    provider,
                    now.accounts.map { KnownAccount(it.id, it.name) },
                )
            val choice = choices.receive()
            showFinishing()
            return ask(now, HubSignInRequest.Choose(now.id, choice))
        }

        private suspend fun prove(now: SignInProgress, text: String): SignInProgress {
            showFinishing()
            repeat(TRIES) {
                val answer = ask(now, HubSignInRequest.Prove(now.id, text))
                val canTryAgain =
                    answer.stage == now.stage && answer.problem == SignInProblem.Network
                if (!canTryAgain) return answer
                delay(pause)
            }
            throw Stopped(SignInError.HubOffline)
        }

        private suspend fun look(now: SignInProgress): SignInProgress =
            ask(now, HubSignInRequest.Look(now.id))

        /**
         * Sends [request] again when no answer comes. The hub can have heard it all the same, so
         * this looks first if the sign-in has moved on.
         */
        private suspend fun ask(now: SignInProgress, request: HubSignInRequest): SignInProgress {
            repeat(TRIES) { count ->
                if (count > 0) {
                    delay(pause)
                    val seen = hub(HubSignInRequest.Look(now.id))
                    if (seen !is HubAnswer.Unreachable) {
                        val progress = seen.orStop() ?: throw Stopped(SignInError.Expired)
                        if (progress.stage != now.stage) return progress
                    }
                }
                val answer = hub(request)
                if (answer !is HubAnswer.Unreachable) {
                    return answer.orStop() ?: throw Stopped(SignInError.Expired)
                }
            }
            throw Stopped(SignInError.HubAway)
        }

        private fun HubAnswer<SignInProgress?>.orStop(): SignInProgress? =
            if (this is HubAnswer.Ok) value else throw Stopped(SignInError.HubAway)

        private fun showFinishing() {
            mutableState.value = SignInState.Finishing(provider)
        }

        private fun succeed(now: SignInProgress) {
            id = null
            val name = now.accountName ?: provider.displayName
            mutableState.value = SignInState.Success(provider, name)
        }

        fun fail(error: SignInError) {
            endOnHub()
            mutableState.value = SignInState.Failed(provider, error)
        }

        fun endOnHub() {
            val open = id ?: return
            id = null
            scope.launch { hub(HubSignInRequest.End(open)) }
        }
    }

    private sealed interface Arrival {
        class Back(val browser: BrowserReturn) : Arrival

        class Pasted(val text: String) : Arrival
    }

    private class Stopped(val error: SignInError) : Exception(error.name)

    private companion object {
        const val TRIES = 5
        val pause = 2.seconds
    }
}

/** A browser that came back while the hub took a pasted text still waits for its page. */
private suspend fun Deferred<BrowserReturn>.finish(answer: SignInProgress) {
    if (!isCompleted) return cancel()
    await().use {
        if (answer.stage == SignInStage.Failed) it.showFailure() else it.sendToApp()
    }
}

internal fun SignInProblem?.toError(): SignInError =
    when (this) {
        SignInProblem.Denied -> SignInError.Denied
        SignInProblem.TooLate,
        SignInProblem.Gone -> SignInError.Expired
        SignInProblem.OtherAccount -> SignInError.DifferentAccount
        SignInProblem.Network -> SignInError.HubOffline
        SignInProblem.UnsafePage -> SignInError.UnsafePage
        SignInProblem.NotSaved -> SignInError.NotSaved
        else -> SignInError.Unknown
    }
