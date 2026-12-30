package dev.sebastiano.headroom.hub

import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.SignInController
import dev.sebastiano.headroom.signin.SignInError
import dev.sebastiano.headroom.signin.SignInState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn

/**
 * Lets nobody sign in on this device while it has a hub. The account would be one of the device's
 * own ones, which do not show then.
 */
class HubSignInGuard(
    private val own: SignInController,
    scope: CoroutineScope,
    private val hasHub: () -> Boolean,
) : SignInController by own {
    private val refused = MutableStateFlow<SignInState.Failed?>(null)

    override val state: StateFlow<SignInState> =
        combine(own.state, refused) { own, refused -> refused ?: own }
            .stateIn(scope, SharingStarted.Eagerly, own.state.value)

    override fun start(provider: Provider, accountId: String?) {
        if (hasHub()) {
            own.cancel()
            refused.value = SignInState.Failed(provider, SignInError.OnHub)
        } else {
            refused.value = null
            own.start(provider, accountId)
        }
    }

    override fun retry() {
        val provider = refused.value?.provider
        if (provider == null) own.retry() else start(provider, accountId = null)
    }

    override fun cancel() {
        refused.value = null
        own.cancel()
    }
}
