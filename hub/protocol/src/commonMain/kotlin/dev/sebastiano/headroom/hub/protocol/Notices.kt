package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** Messages of the hub that the user must not miss. */
public object HubNoticePaths {
    /** `GET` [LiveNotices]. The parameter [AFTER] has the number of the last one that is known. */
    public const val NOTICES: String = "/v1/notices"

    public const val AFTER: String = "after"
}

/**
 * The notices after the one that the app asked for, oldest first.
 *
 * @property isIncomplete whether there were more, which the hub has deleted since.
 */
@Serializable
public data class LiveNotices(val notices: List<LiveNotice>, val isIncomplete: Boolean = false)

/**
 * What became of a reset that was about to expire.
 *
 * @property number only grows. [LiveState.lastNotice] has the newest one.
 * @property at when it happened, in milliseconds since 1970, as [expiresAt].
 * @property accountName the name that the account had then.
 * @property reason why the reset was not used, when the hub knows.
 * @property isTriedAgain whether the hub goes on trying until shortly before the reset expires.
 * @property givenBack how much of each limit was used, and is now given back.
 */
@Serializable
public data class LiveNotice(
    val number: Long,
    val at: Long,
    val kind: LiveNoticeKind = LiveNoticeKind.Unknown,
    val accountId: String,
    val provider: String,
    val accountName: String,
    val poolLabel: String,
    val expiresAt: Long,
    val reason: LiveNoticeReason? = null,
    val isTriedAgain: Boolean = false,
    val givenBack: List<LiveGivenBack> = emptyList(),
)

@Serializable public data class LiveGivenBack(val label: String, val percent: Double)

/** An app says nothing about an [Unknown] one, which a newer hub has sent. */
@Serializable
public enum class LiveNoticeKind {
    @SerialName("resetUsed") ResetUsed,

    /** The answer got lost. */
    @SerialName("resetMayBeUsed") ResetMayBeUsed,
    @SerialName("resetNotUsed") ResetNotUsed,

    /** It expired while the hub was still trying. */
    @SerialName("resetLost") ResetLost,
    @SerialName("unknown") Unknown,
}

@Serializable
public enum class LiveNoticeReason {
    @SerialName("signInAgain") SignInAgain,

    /** An earlier attempt of the account is not clear. */
    @SerialName("blocked") Blocked,

    /** No new numbers of the provider showed that the reset is still there. */
    @SerialName("notSynced") NotSynced,

    /** The provider did not say what time it is, so the reset may expire sooner than it seems. */
    @SerialName("noClock") NoClock,

    /** The provider says that the reset can no longer be used. */
    @SerialName("notEligible") NotEligible,
    @SerialName("unknown") Unknown,
}
