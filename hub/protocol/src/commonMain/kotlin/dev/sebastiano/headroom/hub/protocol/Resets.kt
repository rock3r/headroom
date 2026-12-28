package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

/** How a paired device uses a reset. Each path needs the device token. */
public object HubResetPaths {
    /**
     * `PUT` a [UseReset], with a new random key for each decision of the user. The answer is the
     * [LiveAttempt] when it is over, or a [ResetRefusal] with status 409. The same request again
     * never uses a second reset: it gets the same attempt. So an app that got no answer sends it
     * again.
     */
    public fun attempt(accountId: String, key: String): String =
        "/v1/accounts/$accountId/resets/attempts/$key"

    /** `POST` without a body. The hub looks if the reset was used. See [LiveAttemptAction]. */
    public fun check(accountId: String, key: String): String = "${attempt(accountId, key)}/check"

    /** `POST` without a body. The hub sends the same request for the same reset again. */
    public fun retry(accountId: String, key: String): String = "${attempt(accountId, key)}/retry"

    /** `POST` without a body. The user gives up on it, and can use another reset. */
    public fun close(accountId: String, key: String): String = "${attempt(accountId, key)}/close"

    /**
     * `POST` without a body, when the user has looked at the resets of an account with
     * [LiveAccount.needsCheck]. The hub may then use them by itself again.
     */
    public fun confirm(accountId: String): String = "/v1/accounts/$accountId/resets/confirm"

    /**
     * `PUT` without a body, with a new random key for each decision of the user. The hub asks the
     * provider for another reset. The answer is a [LiveAsk], or a [ResetRefusal] with status 409.
     * An app that got no answer sends the same request again, and the provider does not count it as
     * a second one.
     */
    public fun ask(accountId: String, key: String): String =
        "/v1/accounts/$accountId/resets/asks/$key"
}

/**
 * What the provider said when the user asked for another reset.
 *
 * @property retryAt when asking again may work, in milliseconds since 1970, if the hub knows it.
 */
@Serializable public data class LiveAsk(val answer: LiveAskAnswer, val retryAt: Long? = null)

/** An older app reads an answer that it does not know as [Unknown]. */
@Serializable(with = LiveAskAnswerSerializer::class)
public enum class LiveAskAnswer(internal val wireName: String) {
    /** The account has another reset. */
    Granted("granted"),
    NotYet("notYet"),
    /** The provider got too many requests. */
    Throttled("throttled"),
    SignInAgain("signInAgain"),
    Network("network"),
    /** This account cannot ask. */
    Unsupported("unsupported"),
    Unknown("unknown"),
}

/**
 * Uses one reset.
 *
 * @property ticket the one that the user saw: [LiveResetPool.ticket], or [LiveDoubt.ticket] after a
 *   warning.
 */
@Serializable public data class UseReset(val poolId: String, val ticket: String)

/**
 * The provider still shows a reset that Headroom has used. A normal ticket would let the user use a
 * second one by mistake.
 *
 * @property ticket works like [LiveResetPool.ticket]. An app must warn the user first.
 * @property usedAt when that reset was used, in milliseconds since 1970.
 */
@Serializable public data class LiveDoubt(val ticket: String, val usedAt: Long)

/**
 * One attempt to use a reset. All times are in milliseconds since 1970.
 *
 * @property key the one from the app, or from the hub when it started the attempt itself.
 * @property expiresAt when the reset expires, when the provider says it.
 * @property answer what the provider or the hub said last.
 * @property resetsLeft how many resets there are after this one, when the provider says it.
 * @property retryAt when the provider takes a new request, when it said so.
 * @property can what a device can do with an attempt that is not clear: see [LiveAttemptAction].
 */
@Serializable
public data class LiveAttempt(
    val key: String,
    val poolId: String,
    val poolLabel: String,
    val state: LiveAttemptState,
    val at: Long,
    val expiresAt: Long? = null,
    val isAutomatic: Boolean = false,
    val answer: LiveAttemptAnswer? = null,
    val resetsLeft: Int? = null,
    val retryAt: Long? = null,
    val can: Set<String> = emptySet(),
)

/** Names of what a device can do with an attempt. An app ignores a name that it does not know. */
public object LiveAttemptAction {
    public const val CHECK: String = "check"
    public const val RETRY: String = "retry"
    public const val CLOSE: String = "close"
}

/** An older app reads a state that it does not know as [Unconfirmed]. */
@Serializable(with = LiveAttemptStateSerializer::class)
public enum class LiveAttemptState(internal val wireName: String) {
    /** The hub waits for the provider. */
    Sending("sending"),
    Used("used"),
    /** The attempt is over, and it used nothing. */
    NotUsed("notUsed"),
    /** Nobody knows if the reset was used. The account uses no other one until that is clear. */
    Unconfirmed("unconfirmed"),
    /** Nobody knows, and the user gave up, or the reset has expired. */
    Closed("closed"),
}

/** An older app reads an answer that it does not know as [Unknown]. */
@Serializable(with = LiveAttemptAnswerSerializer::class)
public enum class LiveAttemptAnswer(internal val wireName: String) {
    NothingToReset("nothingToReset"),
    NoReset("noReset"),
    Cooldown("cooldown"),
    NotEligible("notEligible"),
    RateLimited("rateLimited"),
    SignInAgain("signInAgain"),
    Network("network"),
    /** The resets at the provider were not those that the user saw. */
    Changed("changed"),
    /** The reset expired before it was clear if it was used. */
    Expired("expired"),
    /** The provider did not say what time it is, so the hub did not use the reset by itself. */
    NoClock("noClock"),
    /** The hub does not use a reset by itself in the last minute before it expires. */
    TooLate("tooLate"),
    Unknown("unknown"),
}

@Serializable public data class ResetRefusal(val reason: ResetRefusalReason)

/** Why the hub did not even start an attempt. An older app reads a new reason as [Unknown]. */
@Serializable(with = ResetRefusalReasonSerializer::class)
public enum class ResetRefusalReason(internal val wireName: String) {
    /** Another attempt of the account is not over yet. */
    Busy("busy"),
    /** The resets have changed. The app shows the new ones and asks the user again. */
    OldTicket("oldTicket"),
    /** The key belongs to an attempt with other content. */
    OtherRequest("otherRequest"),
    /** The hub cannot do this with the attempt: see [LiveAttempt.can]. */
    NotPossible("notPossible"),
    Unknown("unknown"),
}

internal object LiveAttemptStateSerializer :
    KSerializer<LiveAttemptState> by named(
        "LiveAttemptState",
        LiveAttemptState.entries,
        LiveAttemptState.Unconfirmed,
        { it.wireName },
    )

internal object LiveAskAnswerSerializer :
    KSerializer<LiveAskAnswer> by named(
        "LiveAskAnswer",
        LiveAskAnswer.entries,
        LiveAskAnswer.Unknown,
        { it.wireName },
    )

internal object LiveAttemptAnswerSerializer :
    KSerializer<LiveAttemptAnswer> by named(
        "LiveAttemptAnswer",
        LiveAttemptAnswer.entries,
        LiveAttemptAnswer.Unknown,
        { it.wireName },
    )

internal object ResetRefusalReasonSerializer :
    KSerializer<ResetRefusalReason> by named(
        "ResetRefusalReason",
        ResetRefusalReason.entries,
        ResetRefusalReason.Unknown,
        { it.wireName },
    )
