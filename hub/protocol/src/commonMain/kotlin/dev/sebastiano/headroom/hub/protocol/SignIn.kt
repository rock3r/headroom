package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

/**
 * How a paired device signs in to a provider for the hub. The hub keeps the sign-in: no answer has
 * a token or a key. A device has one sign-in at a time, and it ends after some minutes.
 */
public object HubSignInPaths {
    /** `POST` a [SignInRequest]. The answer is a [SignInProgress]. */
    public const val SIGN_INS: String = "/v1/sign-ins"

    /** `GET` a [SignInProgress], or `DELETE` to end it. 404 means that it is over. */
    public fun signIn(id: String): String = "$SIGN_INS/$id"

    /** `POST` a [SignInProof]. The answer is a [SignInProgress]. */
    public fun proof(id: String): String = "$SIGN_INS/$id/proof"

    /** `POST` a [SignInChoice] at [SignInStage.Compare]. The answer is a [SignInProgress]. */
    public fun choice(id: String): String = "$SIGN_INS/$id/choice"
}

/**
 * @property provider its ID.
 * @property accountId the account that needs a new sign-in, or null to add an account.
 * @property port where the device listens for the browser, for a provider that sends the browser
 *   back to its own computer. Null when nothing listens: the user then pastes a text.
 * @property link [ZCODE] or [CURSOR], to give the account [accountId] a second sign-in there. Its
 *   own sign-in stays.
 */
@Serializable
public data class SignInRequest(
    val provider: String,
    val accountId: String? = null,
    val port: Int? = null,
    val link: String? = null,
) {
    public companion object {
        /** For a Z.AI account: its resets need it. */
        public const val ZCODE: String = "zcode"

        /** For a Grok account: the limits of its Cursor models need it. */
        public const val CURSOR: String = "cursor"
    }
}

/**
 * What the user brings back: an API key, or the whole address that the browser came back with. A
 * code from a page has the `state` after a `#`.
 */
@Serializable public data class SignInProof(val text: String)

/**
 * The answer to "Is this another account?".
 *
 * @property accountId the account that it is, or null when it is another one.
 * @property isSure false when the user does not know. The hub then uses no resets for the account.
 */
@Serializable
public data class SignInChoice(val accountId: String? = null, val isSure: Boolean = true)

/**
 * Where a sign-in is.
 *
 * @property url the page to open, at [SignInStage.Browser] and [SignInStage.Code].
 * @property state must be in the page's address and in the one that the browser comes back with.
 * @property code what the user types at the page. Null when the page asks for none.
 * @property accounts what the new account can be the same as, at [SignInStage.Compare].
 * @property accountId the saved account, at [SignInStage.Done].
 * @property isNew whether the hub did not have that account before.
 * @property problem why it failed, or why the last [SignInProof] was not right.
 * @property accountName the name of the saved account at [SignInStage.Done]. At
 *   [SignInStage.Failed], the one that the user signed in to by mistake, if the hub has it too.
 */
@Serializable
public data class SignInProgress(
    val id: String,
    val stage: SignInStage,
    val secondsLeft: Int,
    val url: String? = null,
    val state: String? = null,
    val code: String? = null,
    val accounts: List<SignInAccount> = emptyList(),
    val accountId: String? = null,
    val isNew: Boolean = false,
    val problem: SignInProblem? = null,
    val accountName: String? = null,
)

@Serializable public data class SignInAccount(val id: String, val name: String)

/** An older app reads a stage that it does not know as [Unknown], and sends the user away. */
@Serializable(with = SignInStageSerializer::class)
public enum class SignInStage(internal val wireName: String) {
    /** Open the page, and send back the address that the browser comes back with. */
    Browser("browser"),
    /** Show the code and the page. The hub finds out by itself when the user is done. */
    Code("code"),
    /** Ask for an API key. */
    Key("key"),
    /** The hub waits for the provider. */
    Working("working"),
    /** Ask if it is one of the hub's accounts. */
    Compare("compare"),
    Done("done"),
    Failed("failed"),
    Unknown("unknown"),
}

/** An older app reads a problem that it does not know as [Unknown]. */
@Serializable(with = SignInProblemSerializer::class)
public enum class SignInProblem(internal val wireName: String) {
    /** The text is not from the page of this sign-in. */
    WrongText("wrongText"),
    /** An API key cannot look like this. */
    NotAKey("notAKey"),
    KeyRefused("keyRefused"),
    /** The provider accepts the key, but does not say the quota. */
    NoQuota("noQuota"),
    /** The hub cannot reach the provider. */
    Network("network"),
    /** Nobody finished it at the provider in time. */
    TooLate("tooLate"),
    /** The provider, or the user there, said no. */
    Denied("denied"),
    /** The provider did not accept the result. */
    Refused("refused"),
    /** The page of the provider is not safe to open. */
    UnsafePage("unsafePage"),
    /** The user signed in to another account than the one that needs it. */
    OtherAccount("otherAccount"),
    /** The time was over, or the account or the device is gone. */
    Gone("gone"),
    /** The hub could not write it to its disk. */
    NotSaved("notSaved"),
    Unknown("unknown"),
}

internal object SignInStageSerializer :
    KSerializer<SignInStage> by named(
        "SignInStage",
        SignInStage.entries,
        SignInStage.Unknown,
        { it.wireName },
    )

internal object SignInProblemSerializer :
    KSerializer<SignInProblem> by named(
        "SignInProblem",
        SignInProblem.entries,
        SignInProblem.Unknown,
        { it.wireName },
    )
