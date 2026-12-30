package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.client.HubView
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.LiveSettings
import dev.sebastiano.headroom.hub.protocol.LiveState
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.LinkedSignIn
import dev.sebastiano.headroom.signin.ServiceSignInState
import dev.sebastiano.headroom.signin.SignInController
import dev.sebastiano.headroom.signin.SignInError
import dev.sebastiano.headroom.signin.SignInState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest

@OptIn(ExperimentalCoroutinesApi::class)
class HubOrOwnSignInTest {
    private val hub = FakeSignIn()
    private val own = FakeSignIn()
    private var place = SignInPlace.Own

    @Test
    fun `without a hub this device signs in`() = runTest {
        val signIn = signIn()
        signIn.start(Provider.Claude, "a")
        signIn.submitCode("code")
        runCurrent()
        assertEquals(SignInState.Starting(Provider.Claude), signIn.state.value)
        assertEquals(listOf("start a", "code"), own.calls - "cancel")
        assertEquals(emptyList(), hub.calls)
    }

    @Test
    fun `with a hub the hub does all of it`() = runTest {
        place = SignInPlace.Hub
        val signIn = signIn()
        signIn.start(Provider.ZAi, "a")
        signIn.submitApiKey("key")
        signIn.answerSameAccount("b", isSure = true)
        signIn.retry()
        runCurrent()
        assertEquals(SignInState.Starting(Provider.ZAi), signIn.state.value)
        assertEquals(listOf("start a", "key", "b true", "retry"), hub.calls)
        assertEquals(emptyList(), own.calls - "cancel")
    }

    @Test
    fun `an open sign-in stays where it began`() = runTest {
        val signIn = signIn()
        signIn.start(Provider.Claude)
        place = SignInPlace.Hub
        signIn.submitCode("code")
        assertEquals("code", own.calls.last())
        signIn.start(Provider.Claude)
        assertEquals("cancel", own.calls.last())
        assertEquals(listOf("start null"), hub.calls)
    }

    @Test
    fun `a hub that does not allow it says so until the user tries again`() = runTest {
        place = SignInPlace.Nowhere
        val signIn = signIn()
        signIn.start(Provider.Claude, "a")
        runCurrent()
        val refused = SignInState.Failed(Provider.Claude, SignInError.OnHub)
        assertEquals(refused, signIn.state.value)
        signIn.retry()
        runCurrent()
        assertEquals(refused, signIn.state.value)
        assertEquals(emptyList(), (own.calls - "cancel") + hub.calls)

        place = SignInPlace.Hub
        signIn.retry()
        runCurrent()
        assertEquals(SignInState.Starting(Provider.Claude), signIn.state.value)
        assertEquals(listOf("start a"), hub.calls)
        signIn.cancel()
        runCurrent()
        assertEquals(SignInState.Idle, signIn.state.value)
    }

    @Test
    fun `a second sign-in runs on a hub that allows it`() = runTest {
        val onHub = FakeLinkedSignIn()
        val here = FakeLinkedSignIn()
        val signIn = HubOrOwnLinkedSignIn(onHub, here, backgroundScope) { place }
        signIn.prepare("a")
        signIn.start("a")
        place = SignInPlace.Hub
        signIn.prepare("a")
        signIn.start("a")
        signIn.start("a")
        runCurrent()
        assertEquals(ServiceSignInState.Starting("a"), signIn.state.value)
        assertEquals(listOf("prepare a", "start a", "cancel"), here.calls)
        assertEquals(listOf("prepare a", "start a", "start a"), onHub.calls)

        place = SignInPlace.Nowhere
        signIn.start("a")
        assertEquals("start a", here.calls.last())
        assertEquals("cancel", onHub.calls.last())
    }

    @Test
    fun `the hub says if this device can sign in for it`() {
        assertEquals(SignInPlace.Own, signInPlace(null))
        assertEquals(SignInPlace.Hub, signInPlace(HubView(null, isLive = false)))
        val state = LiveState(1, emptyList(), LiveSettings(30, keepLongHistory = true))
        assertEquals(SignInPlace.Nowhere, signInPlace(HubView(state, isLive = true)))
        val open = state.copy(can = setOf(LiveCapability.ADD_ACCOUNT))
        assertEquals(SignInPlace.Hub, signInPlace(HubView(open, isLive = true)))
    }

    private fun TestScope.signIn() = HubOrOwnSignIn(hub, own, backgroundScope) { place }
}

private class FakeSignIn : SignInController {
    val calls = mutableListOf<String>()
    override val state = MutableStateFlow<SignInState>(SignInState.Idle)

    override fun start(provider: Provider, accountId: String?) {
        calls += "start $accountId"
        state.value = SignInState.Starting(provider)
    }

    override fun submitCode(code: String) {
        calls += code
    }

    override fun submitApiKey(key: String) {
        calls += key
    }

    override fun answerSameAccount(accountId: String?, isSure: Boolean) {
        calls += "$accountId $isSure"
    }

    override fun retry() {
        calls += "retry"
    }

    override fun cancel() {
        calls += "cancel"
        state.value = SignInState.Idle
    }
}

private class FakeLinkedSignIn : LinkedSignIn {
    val calls = mutableListOf<String>()
    override val state = MutableStateFlow<ServiceSignInState>(ServiceSignInState.Idle)

    override fun prepare(accountId: String) {
        calls += "prepare $accountId"
    }

    override fun start(accountId: String) {
        calls += "start $accountId"
        state.value = ServiceSignInState.Starting(accountId)
    }

    override fun cancel() {
        calls += "cancel"
        state.value = ServiceSignInState.Idle
    }
}
