package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.auth.BrowserReceiver
import dev.sebastiano.headroom.auth.BrowserReturn
import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInAccount
import dev.sebastiano.headroom.hub.protocol.SignInChoice
import dev.sebastiano.headroom.hub.protocol.SignInProblem
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.ApiKeyRejection
import dev.sebastiano.headroom.signin.KnownAccount
import dev.sebastiano.headroom.signin.SignInError
import dev.sebastiano.headroom.signin.SignInState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertIs
import kotlin.test.assertTrue
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.delay
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.withContext
import kotlinx.coroutines.yield

@OptIn(ExperimentalCoroutinesApi::class)
class HubSignInTest {
    private val requests = mutableListOf<HubSignInRequest>()
    private val answers = ArrayDeque<HubAnswer<SignInProgress?>>()
    private val steps = FakeRemoteSteps()

    /** Happens while the hub looks at a result. */
    private var whileAsking = {}

    private val browser =
        SignInProgress("s", SignInStage.Browser, 600, url = PAGE, state = "state-1")
    private val done =
        SignInProgress("s", SignInStage.Done, 600, accountId = "a", accountName = "Work")
    private val network = browser.copy(problem = SignInProblem.Network)

    @Test
    fun `the browser comes back and the hub has the account`() = runTest {
        val signIn = signIn(browser, done)
        signIn.start(Provider.Claude, "a")
        assertEquals("starting", signIn.step())
        runCurrent()
        val shown = assertIs<SignInState.Browser>(signIn.state.value)
        assertEquals(PAGE, shown.authorizationUrl)
        assertFalse(shown.codeRejected)

        steps.comeBack()
        runCurrent()
        assertEquals(SignInState.Success(Provider.Claude, "Work"), signIn.state.value)
        assertEquals("app", steps.page)
        val start = HubSignInRequest.Start(SignInRequest("claude", "a", PORT))
        assertEquals(listOf(start, HubSignInRequest.Prove("s", ADDRESS)), requests)
        assertTrue(steps.isClosed)
    }

    @Test
    fun `a page that is not the provider's is never shown`() = runTest {
        val signIn = signIn(browser.copy(url = "https://example.com"))
        signIn.start(Provider.Claude, null)
        advanceTimeBy(1.minutes)
        assertEquals(SignInError.UnsafePage, signIn.error())
        assertEquals(HubSignInRequest.End("s"), requests.last())
        assertTrue(steps.isClosed)

        val code = SignInProgress("s", SignInStage.Code, 600, url = "https://e.com", code = "A")
        val other = signIn(code)
        other.start(Provider.Copilot, null)
        advanceTimeBy(1.minutes)
        assertEquals(SignInError.UnsafePage, other.error())
    }

    @Test
    fun `a wrong text can be pasted again while the browser can still come back`() = runTest {
        val signIn = signIn(browser, browser.copy(problem = SignInProblem.WrongText), done)
        signIn.start(Provider.Claude, null)
        runCurrent()
        signIn.submitCode(" nonsense ")
        runCurrent()
        assertEquals(HubSignInRequest.Prove("s", "nonsense"), requests.last())
        assertTrue(assertIs<SignInState.Browser>(signIn.state.value).codeRejected)
        steps.comeBack()
        runCurrent()
        assertEquals("success", signIn.step())
    }

    @Test
    fun `a browser that comes back after a pasted text goes to the app too`() = runTest {
        val signIn = signIn(browser)
        signIn.start(Provider.Claude, null)
        runCurrent()
        answers += HubAnswer.Ok(done)
        whileAsking = { steps.comeBack() }
        signIn.submitCode("the right code")
        runCurrent()
        assertEquals("success", signIn.step())
        assertEquals("app", steps.page)
        assertEquals(1, requests.count { it is HubSignInRequest.Prove })
    }

    @Test
    fun `a hub that refuses to start did answer`() = runTest {
        val signIn = signIn()
        answers += HubAnswer.Ok(null)
        signIn.start(Provider.Claude, "gone")
        runCurrent()
        assertEquals(SignInError.Unknown, signIn.error())
        assertTrue(steps.isClosed)
    }

    @Test
    fun `the browser hears it when the sign-in fails`() = runTest {
        val other =
            SignInProgress("s", SignInStage.Failed, 600, problem = SignInProblem.OtherAccount)
        val signIn = signIn(browser, other)
        signIn.start(Provider.Claude, "a")
        runCurrent()
        steps.comeBack()
        runCurrent()
        assertEquals(SignInError.DifferentAccount, signIn.error())
        assertEquals("failure", steps.page)
    }

    @Test
    fun `an answer that gets lost does not end the sign-in`() = runTest {
        val signIn = signIn(browser)
        answers += listOf(HubAnswer.Unreachable, HubAnswer.Ok(done))
        signIn.start(Provider.Claude, null)
        runCurrent()
        steps.comeBack()
        advanceTimeBy(1.minutes)
        assertEquals("success", signIn.step())
        val asked = listOf(HubSignInRequest.Prove("s", ADDRESS), HubSignInRequest.Look("s"))
        assertEquals(asked, requests.drop(1))
    }

    @Test
    fun `a request that the hub did not hear goes again`() = runTest {
        val signIn = signIn(browser)
        answers += listOf(HubAnswer.Unreachable, HubAnswer.Ok(browser), HubAnswer.Ok(done))
        signIn.start(Provider.Claude, null)
        runCurrent()
        steps.comeBack()
        advanceTimeBy(1.minutes)
        assertEquals("success", signIn.step())
        assertEquals(2, requests.count { it is HubSignInRequest.Prove })
    }

    @Test
    fun `it says whose connection does not work`() = runTest {
        val away = signIn()
        away.start(Provider.Claude, null)
        advanceTimeBy(1.minutes)
        assertEquals(SignInError.HubAway, away.error())

        val hubIsOffline = signIn(browser, *Array(9) { network })
        hubIsOffline.start(Provider.Claude, null)
        runCurrent()
        steps.comeBack()
        advanceTimeBy(1.minutes)
        assertEquals(SignInError.HubOffline, hubIsOffline.error())
    }

    @Test
    fun `a code waits until the user has typed it`() = runTest {
        steps.hasBrowser = false
        val code =
            SignInProgress("s", SignInStage.Code, 600, url = "https://github.com/a", code = "A-1")
        val signIn = signIn(code, code, code.copy(stage = SignInStage.Working), done)
        signIn.start(Provider.Copilot, null)
        runCurrent()
        assertEquals("A-1", assertIs<SignInState.DeviceCode>(signIn.state.value).userCode)
        assertEquals(0, steps.timesInFront)
        advanceTimeBy(1.minutes)
        assertEquals("success", signIn.step())
        assertEquals(1, steps.timesInFront)
        assertEquals(null, (requests.first() as HubSignInRequest.Start).request.port)
    }

    @Test
    fun `a key can be wrong and the user says if it is the same account`() = runTest {
        steps.hasBrowser = false
        val key = SignInProgress("s", SignInStage.Key, 600)
        val same =
            SignInProgress(
                "s",
                SignInStage.Compare,
                600,
                accounts = listOf(SignInAccount("a", "Work")),
            )
        val signIn = signIn(key, key.copy(problem = SignInProblem.KeyRefused), same, done)
        signIn.start(Provider.ZAi, null)
        runCurrent()
        assertFalse(assertIs<SignInState.ApiKey>(signIn.state.value).keyRejected)
        signIn.submitApiKey("wrong")
        runCurrent()
        assertEquals(
            ApiKeyRejection.Unauthorized,
            assertIs<SignInState.ApiKey>(signIn.state.value).rejection,
        )
        signIn.submitApiKey("right")
        runCurrent()
        val shown = assertIs<SignInState.SameAccount>(signIn.state.value)
        assertEquals(listOf(KnownAccount("a", "Work")), shown.accounts)
        signIn.submitCode("not now")
        val choice = SignInChoice(isSure = false)
        signIn.answerSameAccount(null, isSure = false)
        runCurrent()
        assertEquals("success", signIn.step())
        assertEquals(HubSignInRequest.Choose("s", choice), requests.last())
    }

    @Test
    fun `cancelling frees the port and ends it on the hub`() = runTest {
        val signIn = signIn(browser)
        signIn.start(Provider.Claude, null)
        runCurrent()
        signIn.cancel()
        runCurrent()
        assertEquals(SignInState.Idle, signIn.state.value)
        assertTrue(steps.isClosed)
        assertEquals(HubSignInRequest.End("s"), requests.last())
    }

    @Test
    fun `a new sign-in waits until the port is free`() = runTest {
        steps.timeToStop = 1.seconds
        val signIn = signIn(browser, browser, browser, browser, browser, browser)
        repeat(3) {
            signIn.start(Provider.Codex, null)
            runCurrent()
        }
        advanceTimeBy(1.minutes)
        assertEquals("browser", signIn.step())
        signIn.cancel()
        signIn.start(Provider.Codex, null)
        advanceTimeBy(1.minutes)
        assertEquals("browser", signIn.step())
    }

    @Test
    fun `a sign-in that is over on the hub can start again`() = runTest {
        val signIn = signIn(browser)
        answers += listOf(HubAnswer.Ok(null), HubAnswer.Ok(null), HubAnswer.Ok(browser))
        signIn.start(Provider.Claude, "a")
        runCurrent()
        steps.comeBack()
        runCurrent()
        assertEquals(SignInError.Expired, signIn.error())
        signIn.retry()
        runCurrent()
        assertEquals("browser", signIn.step())
        assertEquals(2, requests.count { it is HubSignInRequest.Start })
    }

    private fun TestScope.signIn(vararg script: SignInProgress): HubSignIn {
        requests.clear()
        answers.clear()
        answers += script.map { HubAnswer.Ok(it) }
        return HubSignIn(steps, backgroundScope) { request ->
            requests += request
            if (request is HubSignInRequest.Prove) whileAsking()
            yield()
            answers.removeFirstOrNull() ?: HubAnswer.Unreachable
        }
    }

    private fun HubSignIn.step() = state.value::class.simpleName?.lowercase()

    private fun HubSignIn.error() = assertIs<SignInState.Failed>(state.value).error
}

private const val PAGE = "https://claude.com/authorize"
private const val PORT = 54_321
private const val ADDRESS = "http://localhost:54321/callback?code=c&state=state-1"

private class FakeRemoteSteps : RemoteSignInSteps {
    var hasBrowser = true
    var isClosed = false
    private var isPortTaken = false

    /** The real server needs a moment to stop. */
    var timeToStop = Duration.ZERO
    var timesInFront = 0

    /** What the browser shows in the end. */
    var page: String? = null
    private var back = CompletableDeferred<Unit>()

    fun comeBack() {
        back.complete(Unit)
    }

    override suspend fun receive(provider: Provider): BrowserReceiver? {
        if (!hasBrowser) return null
        if (isPortTaken) throw AuthException.SignInFailed("The port is taken")
        isPortTaken = true
        isClosed = false
        back = CompletableDeferred()
        return object : BrowserReceiver {
            override val port = PORT

            override fun accepts(url: String, state: String) = url == PAGE && state == "state-1"

            override suspend fun awaitReturn(state: String): BrowserReturn {
                if (state != "state-1") throw AuthException.SignInFailed("Wrong state")
                try {
                    back.await()
                } finally {
                    withContext(NonCancellable) { delay(timeToStop) }
                }
                return Return()
            }

            override fun close() {
                isClosed = true
                isPortTaken = false
            }
        }
    }

    override fun isCodePage(provider: Provider, url: String) = url.startsWith("https://github.com/")

    override fun isPageOf(service: LinkedServiceOnHub, url: String) = false

    override fun bringAppToFront() {
        timesInFront++
    }

    private inner class Return : BrowserReturn {
        override val address = ADDRESS

        override suspend fun sendToApp() {
            page = "app"
        }

        override suspend fun showFailure() {
            page = "failure"
        }

        override fun close(): Unit = Unit
    }
}
