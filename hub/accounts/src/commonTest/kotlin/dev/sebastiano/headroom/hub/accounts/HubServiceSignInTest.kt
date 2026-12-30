package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubSignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInProblem
import dev.sebastiano.headroom.hub.protocol.SignInProgress
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.hub.protocol.SignInStage
import dev.sebastiano.headroom.signin.ServiceSignInState
import dev.sebastiano.headroom.signin.SignInError
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class HubServiceSignInTest {
    private val requests = mutableListOf<HubSignInRequest>()
    private val reads = mutableListOf<String>()

    /** The hub reads the account's numbers with the new sign-in until this ends. */
    private var reading = CompletableDeferred(true)

    /** How often the app came in front of the page. */
    private var timesInFront = 0
    private var now: HubAnswer<SignInProgress?> = HubAnswer.Unreachable

    private val page = SignInProgress("s", SignInStage.Code, 600, url = PAGE)

    @Test
    fun `the user signs in at the page and the hub has the new numbers`() = runTest {
        reading = CompletableDeferred()
        val signIn = signIn(page)
        signIn.start("a")
        assertEquals(ServiceSignInState.Starting("a"), signIn.state.value)
        runCurrent()
        assertEquals(ServiceSignInState.Waiting("a", PAGE, 1), signIn.state.value)
        val request = SignInRequest("zai", "a", link = SignInRequest.ZCODE)
        assertEquals<List<HubSignInRequest>>(listOf(HubSignInRequest.Start(request)), requests)

        now = HubAnswer.Ok(page.copy(stage = SignInStage.Working, url = null))
        advanceTimeBy(5.seconds)
        assertEquals(ServiceSignInState.Waiting("a", PAGE, 1), signIn.state.value)
        now = HubAnswer.Ok(page.copy(stage = SignInStage.Done, url = null, accountId = "a"))
        advanceTimeBy(5.seconds)
        assertEquals(listOf("a"), reads)
        assertEquals(1, timesInFront)
        assertEquals(ServiceSignInState.Reading("a"), signIn.state.value)
        signIn.start("a")
        reading.complete(true)
        runCurrent()
        assertEquals(ServiceSignInState.Done("a"), signIn.state.value)

        signIn.cancel()
        runCurrent()
        assertEquals(0, requests.count { it is HubSignInRequest.End })
        assertEquals(1, requests.count { it is HubSignInRequest.Start })
    }

    @Test
    fun `without new numbers only the reading is tried again`() = runTest {
        reading = CompletableDeferred(false)
        val signIn = signIn(page.copy(stage = SignInStage.Done, url = null, accountId = "a"))
        signIn.start("a")
        runCurrent()
        assertEquals(ServiceSignInState.Failed("a", SignInError.NotRead), signIn.state.value)

        reading = CompletableDeferred()
        signIn.start("a")
        runCurrent()
        assertEquals(ServiceSignInState.Reading("a"), signIn.state.value)
        reading.complete(true)
        runCurrent()
        assertEquals(ServiceSignInState.Done("a"), signIn.state.value)
        assertEquals(listOf("a", "a"), reads)
        assertEquals(1, requests.size)

        signIn.start("a")
        runCurrent()
        assertEquals(2, requests.size)
    }

    @Test
    fun `Cursor is asked for by its own name`() = runTest {
        val signIn = signIn(page, LinkedServiceOnHub.Cursor)
        signIn.start("g")
        runCurrent()
        val request = SignInRequest("grok", "g", link = SignInRequest.CURSOR)
        assertEquals<List<HubSignInRequest>>(listOf(HubSignInRequest.Start(request)), requests)
    }

    @Test
    fun `asking again opens the same page again`() = runTest {
        val signIn = signIn(page)
        signIn.start("a")
        signIn.start("a")
        runCurrent()
        signIn.start("a")
        advanceTimeBy(5.seconds)
        assertEquals(ServiceSignInState.Waiting("a", PAGE, 2), signIn.state.value)
        assertEquals(1, requests.count { it is HubSignInRequest.Start })

        signIn.start("b")
        runCurrent()
        assertEquals(ServiceSignInState.Waiting("b", PAGE, 1), signIn.state.value)
        assertEquals(2, requests.count { it is HubSignInRequest.Start })
        assertEquals(1, requests.count { it is HubSignInRequest.End })
    }

    @Test
    fun `a page of another site is never shown`() = runTest {
        val signIn = signIn(page.copy(url = "https://example.com"))
        signIn.start("a")
        runCurrent()
        assertEquals(ServiceSignInState.Failed("a", SignInError.UnsafePage), signIn.state.value)
        assertEquals(HubSignInRequest.End("s"), requests.last())
    }

    @Test
    fun `a hub that asks for something else did not understand`() = runTest {
        val signIn = signIn(page.copy(stage = SignInStage.Key, url = null))
        signIn.start("a")
        runCurrent()
        assertEquals(ServiceSignInState.Failed("a", SignInError.Unknown), signIn.state.value)
        assertEquals(HubSignInRequest.End("s"), requests.last())
    }

    @Test
    fun `the user hears whose sign-in it was`() = runTest {
        val signIn = signIn(page)
        signIn.start("a")
        runCurrent()
        now =
            HubAnswer.Ok(
                page.copy(
                    stage = SignInStage.Failed,
                    problem = SignInProblem.OtherAccount,
                    accountName = "Work",
                ),
            )
        advanceTimeBy(5.seconds)
        val failed =
            ServiceSignInState.Failed("a", SignInError.DifferentAccount, otherAccount = "Work")
        assertEquals(failed, signIn.state.value)
        assertEquals(emptyList(), reads)

        now = HubAnswer.Ok(page)
        signIn.start("a")
        runCurrent()
        assertIs<ServiceSignInState.Waiting>(signIn.state.value)
    }

    @Test
    fun `a short silence of the hub ends nothing`() = runTest {
        val signIn = signIn(page)
        signIn.start("a")
        runCurrent()
        now = HubAnswer.Unreachable
        advanceTimeBy(5.seconds)
        now = HubAnswer.Ok(page)
        advanceTimeBy(5.seconds)
        assertIs<ServiceSignInState.Waiting>(signIn.state.value)

        now = HubAnswer.Unreachable
        advanceTimeBy(1.minutes)
        assertEquals(ServiceSignInState.Failed("a", SignInError.HubAway), signIn.state.value)
    }

    @Test
    fun `a sign-in that the hub forgot has expired`() = runTest {
        val signIn = signIn(page)
        signIn.start("a")
        runCurrent()
        now = HubAnswer.Ok(null)
        advanceTimeBy(5.seconds)
        assertEquals(ServiceSignInState.Failed("a", SignInError.Expired), signIn.state.value)
    }

    @Test
    fun `cancel ends it on the hub`() = runTest {
        val signIn = signIn(page)
        signIn.start("a")
        runCurrent()
        signIn.cancel()
        advanceTimeBy(1.minutes)
        assertEquals(ServiceSignInState.Idle, signIn.state.value)
        assertEquals(HubSignInRequest.End("s"), requests.last())
    }

    private fun TestScope.signIn(
        first: SignInProgress,
        service: LinkedServiceOnHub = LinkedServiceOnHub.ZCode,
    ): HubServiceSignIn {
        now = HubAnswer.Ok(first)
        return HubServiceSignIn(
            service,
            isPage = { it.startsWith("https://chat.z.ai/") },
            backgroundScope,
            read = {
                reads += it
                reading.await()
            },
            returnToApp = { timesInFront++ },
        ) { request ->
            requests += request
            now
        }
    }
}

private const val PAGE = "https://chat.z.ai/auth?flow=f"
