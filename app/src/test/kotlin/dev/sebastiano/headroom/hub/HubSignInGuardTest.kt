package dev.sebastiano.headroom.hub

import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.FakeSignInController
import dev.sebastiano.headroom.signin.SignInError
import dev.sebastiano.headroom.signin.SignInState
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertIs
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher

@OptIn(ExperimentalCoroutinesApi::class)
class HubSignInGuardTest {
    private var hasHub = false
    private val own = FakeSignInController()
    private val guard = HubSignInGuard(own, TestScope(UnconfinedTestDispatcher())) { hasHub }

    @Test
    fun `without a hub the sign-in goes on`() {
        guard.start(Provider.Claude)

        assertIs<SignInState.Browser>(guard.state.value)
    }

    @Test
    fun `with a hub no sign-in starts on this device`() {
        hasHub = true

        guard.start(Provider.Claude)

        assertEquals(
            SignInState.Failed(Provider.Claude, SignInError.OnHub),
            guard.state.value,
        )
        assertEquals(SignInState.Idle, own.state.value)
    }

    @Test
    fun `after leaving the hub the user can try again`() {
        hasHub = true
        guard.start(Provider.Claude)
        hasHub = false

        guard.retry()

        assertIs<SignInState.Browser>(guard.state.value)
    }

    @Test
    fun `cancel forgets the refusal`() {
        hasHub = true
        guard.start(Provider.Claude)

        guard.cancel()

        assertEquals(SignInState.Idle, guard.state.value)
    }
}
