package dev.sebastiano.headroom.ui.components

import androidx.annotation.StringRes
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.signin.ServiceSignInState
import dev.sebastiano.headroom.signin.SignInError

/**
 * Why a sign-in stopped. For [SignInError.DifferentAccount], a screen that knows the accounts says
 * more.
 */
@StringRes
internal fun SignInError.text(): Int =
    when (this) {
        SignInError.Denied -> R.string.signin_error_denied
        SignInError.Expired -> R.string.signin_error_expired
        SignInError.Network -> R.string.signin_error_network
        SignInError.OnHub -> R.string.signin_error_on_hub
        SignInError.HubAway -> R.string.signin_error_hub_away
        SignInError.HubOffline -> R.string.signin_error_hub_offline
        SignInError.UnsafePage -> R.string.signin_error_unsafe_page
        SignInError.NotSaved -> R.string.signin_error_not_saved
        SignInError.NotRead -> R.string.signin_error_not_read
        SignInError.DifferentAccount,
        SignInError.Unknown -> R.string.signin_error_unknown
    }

/** Whether the sign-in goes on, so that there is nothing to start again. */
internal val ServiceSignInState?.isRunning: Boolean
    get() =
        this is ServiceSignInState.Starting ||
            this is ServiceSignInState.Waiting ||
            this is ServiceSignInState.Reading
