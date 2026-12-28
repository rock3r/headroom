package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable

/**
 * How an app gives its accounts to the hub. A move is prepared first, and the hub does nothing with
 * its accounts then. It is over when it is committed or aborted: the first of the two wins, for
 * good. All calls can be repeated. Only the device that prepared a move can see or change it.
 */
public object HubMovePaths {
    /**
     * `PUT` a [MoveRequest], with a new random ID for each move. `GET` where the move is. The
     * answers are a [MoveAnswer], or a [MoveRefusal] with status 409. The content of a move cannot
     * change. A prepared move is aborted after 24 hours. Status 404 means that the hub has no such
     * move of this device.
     */
    public fun move(id: String): String = "/v1/moves/$id"

    /** `POST` without a body. The hub takes over all accounts, or none. */
    public fun commit(id: String): String = "${move(id)}/commit"

    /**
     * `POST` without a body. The answer can still be [MoveState.Committed]. A move that the hub
     * does not know is aborted too, so that it can never start.
     */
    public fun abort(id: String): String = "${move(id)}/abort"
}

/** All times in a move are in milliseconds since 1970. */
@Serializable public data class MoveRequest(val accounts: List<MovedAccount>)

/**
 * @property id the one in the app. The hub chooses its own: see [MoveReceipt.hubId].
 * @property provider its ID.
 * @property links the second sign-ins, by [SignInRequest.ZCODE] or [SignInRequest.CURSOR].
 * @property attempts those that may have used a reset, or have.
 * @property needsCheck the app cannot know if an old attempt is missing. The hub then uses no
 *   resets of this account by itself, until the user has looked at them.
 */
@Serializable
public data class MovedAccount(
    val id: String,
    val provider: String,
    val label: String,
    val signIn: MovedSignIn,
    val links: Map<String, MovedSignIn> = emptyMap(),
    val nickname: String? = null,
    val points: List<MovedPoint> = emptyList(),
    val events: List<MovedEvent> = emptyList(),
    val attempts: List<MovedAttempt> = emptyList(),
    val needsCheck: Boolean = true,
)

/** The tokens of one sign-in, or its API key. [toString] leaves them out. */
@Serializable
public data class MovedSignIn(
    val kind: String,
    val accessToken: String,
    val refreshToken: String? = null,
    val expiresAt: Long? = null,
    val providerAccountId: String? = null,
    val label: String? = null,
    val extras: Map<String, String> = emptyMap(),
) {
    override fun toString(): String = "MovedSignIn(kind=$kind)"

    public companion object {
        public const val OAUTH: String = "oauth"
        public const val API_KEY: String = "apiKey"
    }
}

/** One point of the usage history. */
@Serializable
public data class MovedPoint(
    val windowId: String,
    val at: Long,
    val usedPercent: Double,
    val resetsAt: Long? = null,
)

/**
 * One reset that was used or expired.
 *
 * @property kind [USED] or [EXPIRED].
 * @property isFromHeadroom whether Headroom used it.
 * @property givenBack how much of each limit it gave back, in percent.
 * @property attemptKey the key of the attempt in Headroom that used it.
 * @property isSettled false until a sync has seen that the reset is gone.
 */
@Serializable
public data class MovedEvent(
    val poolId: String,
    val poolLabel: String,
    val kind: String,
    val at: Long,
    val expiresAt: Long? = null,
    val isFromHeadroom: Boolean = false,
    val givenBack: Map<LiveWindowKind, Double> = emptyMap(),
    val isEstimated: Boolean = false,
    val attemptKey: String? = null,
    val isSettled: Boolean = true,
) {
    public companion object {
        public const val USED: String = "used"
        public const val EXPIRED: String = "expired"
    }
}

/**
 * One attempt to use a reset.
 *
 * @property state [OPEN], [USED] or [CLOSED].
 * @property targetId the reset that it was for. Null when the app does not know it.
 * @property availableBefore how many resets the pool had before.
 */
@Serializable
public data class MovedAttempt(
    val key: String,
    val poolId: String,
    val at: Long,
    val state: String,
    val targetId: String? = null,
    val expiresAt: Long? = null,
    val availableBefore: Int? = null,
    val isAutomatic: Boolean = false,
) {
    public companion object {
        /** Nobody knows yet if it used its reset. */
        public const val OPEN: String = "open"
        public const val USED: String = "used"
        /** The user gave up on it. It counts as used. */
        public const val CLOSED: String = "closed"
    }
}

/** @property receipts one for each account, unless the move is aborted. */
@Serializable
public data class MoveAnswer(
    val state: MoveState,
    val receipts: List<MoveReceipt> = emptyList(),
)

/**
 * What arrived of one account. The app compares it with what it has sent, before it commits.
 *
 * @property id the one in the app.
 * @property links the names of the second sign-ins that arrived.
 * @property hubId the account's ID on the hub, once the move is committed.
 * @property hadSignIn whether the hub had this account already, and has kept its own sign-in.
 * @property keptLinks the second sign-ins that did not move, because the hub has other ones.
 * @property isUnsure whether the hub cannot know if it had this account already. It then has a new
 *   one, and uses no resets for it: see [LiveAccount.isUnsure].
 */
@Serializable
public data class MoveReceipt(
    val id: String,
    val links: Set<String> = emptySet(),
    val points: Int = 0,
    val events: Int = 0,
    val attempts: Int = 0,
    val hubId: String? = null,
    val hadSignIn: Boolean = false,
    val keptLinks: Set<String> = emptySet(),
    val isUnsure: Boolean = false,
)

/**
 * An older app reads a state that it does not know as [Unknown]. It must then not use its old
 * sign-ins: only [Aborted] says that they are its own again.
 */
@Serializable(with = MoveStateSerializer::class)
public enum class MoveState(internal val wireName: String) {
    /** The hub has all of it, and uses nothing yet. */
    Prepared("prepared"),
    /** The accounts are the hub's now. */
    Committed("committed"),
    /** The hub has deleted what it got, and will never use it. */
    Aborted("aborted"),
    Unknown("unknown"),
}

/** @property accountId the account in the app that has the problem, if it is about one. */
@Serializable public data class MoveRefusal(val problem: MoveProblem, val accountId: String? = null)

/** The hub has changed nothing. An older app reads a problem that it does not know as [Unknown]. */
@Serializable(with = MoveProblemSerializer::class)
public enum class MoveProblem(internal val wireName: String) {
    /** This ID has other content already. */
    OtherContent("otherContent"),
    /** The hub does not know the provider, or cannot read a part of the account. */
    Unreadable("unreadable"),
    /** Two accounts of the move are the same subscription. */
    SameTwice("sameTwice"),
    /** The hub uses a reset of this account right now. The app can ask again soon. */
    Busy("busy"),
    /** An open attempt needs the ZCode sign-in of the app, and the hub has another one. */
    OtherLink("otherLink"),
    Unknown("unknown"),
}

internal object MoveStateSerializer :
    KSerializer<MoveState> by named(
        "MoveState",
        MoveState.entries,
        MoveState.Unknown,
        { it.wireName },
    )

internal object MoveProblemSerializer :
    KSerializer<MoveProblem> by named(
        "MoveProblem",
        MoveProblem.entries,
        MoveProblem.Unknown,
        { it.wireName },
    )
