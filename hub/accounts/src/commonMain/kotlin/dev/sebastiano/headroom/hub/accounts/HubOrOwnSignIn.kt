package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.client.HubView
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.signin.LinkedSignIn
import dev.sebastiano.headroom.signin.ServiceSignInState
import dev.sebastiano.headroom.signin.SignInController
import dev.sebastiano.headroom.signin.SignInError
import dev.sebastiano.headroom.signin.SignInState
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn

/** Who has the accounts, and so who does a sign-in that starts now. */
public enum class SignInPlace {
    /** There is no hub. */
    Own,
    Hub,
    /** The hub has the accounts, but does not let this device sign in for it. */
    Nowhere,
}

/** A hub that never answered gets the sign-in, because it can say best what is wrong. */
internal fun signInPlace(view: HubView?): SignInPlace {
    if (view == null) return SignInPlace.Own
    val can = view.state?.can ?: return SignInPlace.Hub
    return if (LiveCapability.ADD_ACCOUNT in can) SignInPlace.Hub else SignInPlace.Nowhere
}

/**
 * Adding an account, or signing one in again: on the hub while there is one, and on this device
 * without it. Call it from the thread of the [scope].
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class HubOrOwnSignIn(
    private val hub: SignInController,
    private val own: SignInController,
    scope: CoroutineScope,
    private val place: () -> SignInPlace,
) : SignInController {
    private val refused = RefusedSignIn()

    /** Who does the sign-in that is open now. */
    private val now = MutableStateFlow(own)

    /** What the user asked for last, because a hub can change its mind until they try again. */
    private var last: Pair<Provider, String?>? = null

    override val state: StateFlow<SignInState> =
        now.flatMapLatest { it.state }.stateIn(scope, SharingStarted.Eagerly, own.state.value)

    override fun start(provider: Provider, accountId: String?) {
        cancel()
        last = provider to accountId
        now.value =
            when (place()) {
                SignInPlace.Own -> own
                SignInPlace.Hub -> hub
                SignInPlace.Nowhere -> refused
            }
        now.value.start(provider, accountId)
    }

    override fun submitCode(code: String) {
        now.value.submitCode(code)
    }

    override fun submitApiKey(key: String) {
        now.value.submitApiKey(key)
    }

    override fun answerSameAccount(accountId: String?, isSure: Boolean) {
        now.value.answerSameAccount(accountId, isSure)
    }

    override fun retry() {
        val (provider, accountId) = last ?: return
        if (now.value === refused) start(provider, accountId) else now.value.retry()
    }

    override fun cancel() {
        last = null
        now.value.cancel()
    }
}

/** Only says that there is no sign-in here. */
private class RefusedSignIn : SignInController {
    private val mutableState = MutableStateFlow<SignInState>(SignInState.Idle)
    override val state: StateFlow<SignInState> = mutableState.asStateFlow()

    override fun start(provider: Provider, accountId: String?) {
        mutableState.value = SignInState.Failed(provider, SignInError.OnHub)
    }

    override fun submitCode(code: String): Unit = Unit

    override fun submitApiKey(key: String): Unit = Unit

    override fun retry(): Unit = Unit

    override fun cancel() {
        mutableState.value = SignInState.Idle
    }
}

/**
 * A second sign-in of an account: on the hub while there is one that allows it, or else this
 * device's [own] one, which says itself when it is of no use. Call it from the thread of the
 * [scope].
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class HubOrOwnLinkedSignIn(
    private val hub: LinkedSignIn,
    private val own: LinkedSignIn,
    scope: CoroutineScope,
    private val place: () -> SignInPlace,
) : LinkedSignIn {
    /** Who does the sign-in that is open now. */
    private val now = MutableStateFlow(own)

    override val state: StateFlow<ServiceSignInState> =
        now.flatMapLatest { it.state }.stateIn(scope, SharingStarted.Eagerly, own.state.value)

    override fun prepare(accountId: String) {
        chosen().prepare(accountId)
    }

    override fun forgetPrepared(accountId: String) {
        own.forgetPrepared(accountId)
    }

    override fun start(accountId: String) {
        val chosen = chosen()
        if (now.value !== chosen) now.value.cancel()
        now.value = chosen
        chosen.start(accountId)
    }

    override fun cancel() {
        now.value.cancel()
    }

    private fun chosen() = if (place() == SignInPlace.Hub) hub else own
}
