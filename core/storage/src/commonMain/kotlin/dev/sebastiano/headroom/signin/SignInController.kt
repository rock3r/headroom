package dev.sebastiano.headroom.signin

import dev.sebastiano.headroom.model.Provider
import kotlinx.coroutines.flow.StateFlow

/**
 * Drives the sign-in screens. The UI only renders [state] and forwards what the user does; the
 * implementation owns the flow for each provider (browser with a pasted-code fallback, device code,
 * or API key), talks to the auth layer and stores the account on success.
 *
 * The real implementation is wired in [dev.sebastiano.headroom.AppGraph] by the auth layer.
 * [FakeSignInController] serves previews, tests and demo mode until then.
 */
public interface SignInController {
    public val state: StateFlow<SignInState>

    /**
     * Starts signing in to [provider]. The state moves to the provider's first step. With an
     * [accountId], the sign-in is for that existing account, for example after its sign-in expired:
     * it keeps its id, history, name and alerts instead of becoming a new account.
     */
    public fun start(provider: Provider, accountId: String? = null)

    /** The code the user pasted from the browser, for when the automatic return did not work. */
    public fun submitCode(code: String)

    public fun submitApiKey(key: String)

    /**
     * The answer at [SignInState.SameAccount]: the account that it is, or null when it is another
     * one. When the user [isSure] of nothing, the hub uses no resets for the account.
     */
    public fun answerSameAccount(accountId: String?, isSure: Boolean) {}

    /** Starts the same provider again after a failure. */
    public fun retry()

    /** Abandons the sign-in and returns to [SignInState.Idle]. */
    public fun cancel()
}

/** One step of a sign-in. */
public sealed interface SignInState {
    public data object Idle : SignInState

    /**
     * The sign-in has started and its first step is being prepared, for example the browser
     * session. The screen shows the sign-in at once instead of what was there before.
     */
    public data class Starting(val provider: Provider) : SignInState

    /**
     * The provider's sign-in page is open in the browser, and the app waits for it to return. The
     * user can paste the code the page shows instead; [codeRejected] is true after a bad code.
     */
    public data class Browser(
        val provider: Provider,
        val authorizationUrl: String,
        val codeRejected: Boolean = false,
    ) : SignInState

    /** The user enters [userCode] at [verificationUrl] on any device, and the app polls. */
    public data class DeviceCode(
        val provider: Provider,
        val userCode: String,
        val verificationUrl: String,
    ) : SignInState

    /**
     * The provider signs in with an API key. [keyRejected] is true after a bad key; [rejection]
     * says whether the key was malformed, unauthorized, or expired.
     */
    public data class ApiKey(
        val provider: Provider,
        val keyRejected: Boolean = false,
        val rejection: ApiKeyRejection? = if (keyRejected) ApiKeyRejection.Malformed else null,
    ) : SignInState

    /**
     * The provider said yes: the app has the code, the tokens or the key, and is exchanging them,
     * adding the account and fetching its first quotas. Nothing is left for the user to do.
     */
    public data class Finishing(val provider: Provider) : SignInState

    /** Only for a hub: the provider does not say if this is one of the hub's [accounts]. */
    public data class SameAccount(val provider: Provider, val accounts: List<KnownAccount>) :
        SignInState

    public data class Success(val provider: Provider, val accountLabel: String) : SignInState

    public data class Failed(val provider: Provider, val error: SignInError) : SignInState
}

/** An account that the hub has. */
public data class KnownAccount(val id: String, val name: String)

/** Why an API key was not accepted on the key entry step. */
public enum class ApiKeyRejection {
    /** The pasted text is blank or contains spaces. */
    Malformed,
    /** The provider rejected the key as unauthorized. */
    Unauthorized,
    /** The provider reports that the key has expired and must be replaced. */
    Expired,
    /** The key works, but the provider gives no quota for it. */
    NoQuota,
}

/** Why a sign-in stopped. The UI shows a different message for each. */
public enum class SignInError {
    /** The user said no on the provider's page. */
    Denied,
    /** The code or the browser session timed out. */
    Expired,
    Network,
    /** Signing an account in again, the user signed in to another account of the provider. */
    DifferentAccount,
    /** The hub has the accounts, and does not let this device sign in for it. */
    OnHub,
    /** The hub does not answer. */
    HubAway,
    /** The hub cannot reach the provider. */
    HubOffline,
    /** The hub sent a page that is not the provider's. Nobody opened it. */
    UnsafePage,
    /** The hub could not save the account. */
    NotSaved,
    /** The hub has the sign-in, but sent no new numbers. To start again only reads them. */
    NotRead,
    Unknown,
}
