package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.Serializable

/** What a paired device can read and do. Each needs the device token. */
public object HubLivePaths {
    /**
     * `GET`, as server-sent events. The data of each event is a [LiveState]. A comment comes at
     * least every [SECONDS_BETWEEN_SIGNS] seconds. The stream ends when the hub forgets the device.
     */
    public const val EVENTS: String = "/v1/events"

    /** `POST` a [RefreshRequest]. The new numbers come with the events. */
    public const val REFRESH: String = "/v1/refresh"

    /** `PUT` an [AccountOrder]. */
    public const val ORDER: String = "/v1/accounts/order"

    /** `PATCH` with a [SettingsChange]. */
    public const val SETTINGS: String = "/v1/settings"

    public const val SECONDS_BETWEEN_SIGNS: Int = 20

    /** `PATCH` with an [AccountChange], or `DELETE`. */
    public fun account(id: String): String = "/v1/accounts/$id"

    /** `GET` a [LiveHistory]. The parameter [WINDOW] has the ID of the window. */
    public fun history(accountId: String): String = "/v1/accounts/$accountId/history"

    public const val WINDOW: String = "window"
}

/**
 * Names of what a device may do now. They are in [LiveState.can] or in [LiveAccount.can]. An app
 * ignores a name that it does not know.
 */
public object LiveCapability {
    public const val REFRESH: String = "refresh"
    public const val RENAME: String = "rename"
    public const val REMOVE: String = "remove"
    public const val SORT_ACCOUNTS: String = "sortAccounts"
    public const val CHANGE_SETTINGS: String = "changeSettings"
    public const val ADD_ACCOUNT: String = "addAccount"
    public const val SIGN_IN_AGAIN: String = "signInAgain"
    public const val USE_RESET: String = "useReset"

    /** Ask the provider for another reset, see [HubResetPaths.ask]. */
    public const val ASK_FOR_RESET: String = "askForReset"

    /** Say that the account's resets are right, see [HubResetPaths.confirm]. */
    public const val CONFIRM_RESETS: String = "confirmResets"

    /** Give the app's accounts to the hub, see [HubMovePaths]. */
    public const val MOVE_ACCOUNTS: String = "moveAccounts"

    /** Sign in to ZCode for this account, see [SignInRequest.link]. */
    public const val LINK_ZCODE: String = "linkZCode"

    /** Sign in to Cursor for this account, see [SignInRequest.link]. */
    public const val LINK_CURSOR: String = "linkCursor"
}

/**
 * All that a device shows. Each one takes the place of the one before.
 *
 * @property number only grows, also after a restart of the hub. An app ignores a lower one.
 * @property can what this device may do with the hub: see [LiveCapability].
 * @property lastNotice the number of the newest [LiveNotice], or 0 when there is none.
 */
@Serializable
public data class LiveState(
    val number: Long,
    val accounts: List<LiveAccount>,
    val settings: LiveSettings,
    val can: Set<String> = emptySet(),
    val lastNotice: Long = 0,
)

/**
 * @property syncMinutes the time between two syncs. With 0, the hub syncs only when somebody asks.
 * @property keepLongHistory keeps a year of usage history instead of 60 days.
 * @property useResetsMinutes how long before it expires the hub uses a reset by itself. With 0, it
 *   leaves them to the user.
 */
@Serializable
public data class LiveSettings(
    val syncMinutes: Int,
    val keepLongHistory: Boolean,
    val useResetsMinutes: Int = 0,
)

/**
 * One account. All times are in milliseconds since 1970.
 *
 * @property provider its ID. An older app may not know it, and then shows [providerName].
 * @property label what the provider calls the account.
 * @property nickname the user's name for it.
 * @property error why the last sync failed. The [quota] is then an older one.
 * @property isKeyExpired whether the provider says that the API key itself has expired.
 * @property wasInterrupted whether the hub stopped while it renewed this sign-in.
 * @property isUnsure whether this may be the same subscription as another account of the hub.
 * @property can what this device may do with the account: see [LiveCapability].
 * @property attempts to use a reset, oldest first: those that are not clear, and those of the last
 *   day.
 * @property needsCheck whether an app that moved the account here may have used a reset that the
 *   hub does not know. The hub uses none by itself until the user has looked at them.
 * @property mark which subscription this is, as a hash. An app makes the same one from its own
 *   sign-in, and so knows which of its accounts the hub has already. Null when the hub does not
 *   know, when it is older, or when the device is read-only.
 */
@Serializable
public data class LiveAccount(
    val id: String,
    val provider: String,
    val providerName: String,
    val label: String,
    val nickname: String? = null,
    val quota: LiveQuota? = null,
    val error: LiveError? = null,
    val isKeyExpired: Boolean = false,
    val wasInterrupted: Boolean = false,
    val isUnsure: Boolean = false,
    val isRefreshing: Boolean = false,
    val can: Set<String> = emptySet(),
    val attempts: List<LiveAttempt> = emptyList(),
    val needsCheck: Boolean = false,
    val mark: String? = null,
)

/** What the last sync that worked found. */
@Serializable
public data class LiveQuota(
    val fetchedAt: Long,
    val plan: String? = null,
    val windows: List<LiveWindow> = emptyList(),
    val balance: LiveBalance? = null,
    val resets: LiveResets? = null,
    val resetsReadFailed: Boolean = false,
    val cursorLinked: Boolean = false,
    val cursorReadFailed: Boolean = false,
    val sharesCursorPool: Boolean = false,
)

@Serializable public data class LiveBalance(val amount: Double, val unit: String)

/** One usage limit. The fields mean the same as in the apps' `QuotaWindow`. */
@Serializable
public data class LiveWindow(
    val id: String,
    val label: String,
    val kind: LiveWindowKind,
    val usedPercent: Double,
    val resetsAt: Long? = null,
    val lengthSeconds: Long? = null,
    val group: String? = null,
    val isUnlimited: Boolean = false,
    val usedAmount: Double? = null,
    val limitAmount: Double? = null,
    val amountUnit: String? = null,
    val expiresAt: Long? = null,
    val isRecognised: Boolean = true,
    val isSecondary: Boolean = false,
    val parts: List<LiveWindowPart> = emptyList(),
)

@Serializable
public data class LiveWindowPart(
    val id: String,
    val label: String,
    val usedPercent: Double,
    val colorSlot: Int,
)

/** The usage-limit resets of an account. */
@Serializable
public data class LiveResets(
    val pools: List<LiveResetPool> = emptyList(),
    val requiresSignIn: Boolean = false,
    val canAskForMore: Boolean = false,
    val ineligibleReason: String? = null,
)

/**
 * One kind of reset. The fields mean the same as in the apps' `ResetPool`.
 *
 * @property coversKinds which limits a reset restores, by kind. Null when the provider does not say
 *   it in this way.
 * @property coversWindows which limits a reset restores, by the ID of the window.
 * @property ticket goes with a request to use one of these resets, so that nobody decides with old
 *   numbers. Null when the hub would use none now.
 * @property doubt in place of a ticket when the number of resets may be old.
 */
@Serializable
public data class LiveResetPool(
    val id: String,
    val label: String,
    val available: Int,
    val total: Int? = null,
    val status: LiveResetStatus = LiveResetStatus.NotUsableYet,
    val timing: LiveResetTiming? = null,
    val coversKinds: Set<LiveWindowKind>? = null,
    val coversWindows: Set<String> = emptySet(),
    val expiries: List<Long> = emptyList(),
    val ticket: String? = null,
    val doubt: LiveDoubt? = null,
)

/** How much of one window was used over time, oldest first. */
@Serializable public data class LiveHistory(val points: List<LivePoint>)

/**
 * @property at in milliseconds since 1970.
 * @property resetsAt when the window was due to reset at that time, or null when nobody knows.
 */
@Serializable
public data class LivePoint(val at: Long, val usedPercent: Double, val resetsAt: Long? = null)

/** @property accountId the account to sync, or null for all. */
@Serializable public data class RefreshRequest(val accountId: String? = null)

/** What is null stays as it is. @property nickname an empty one removes the name. */
@Serializable public data class AccountChange(val nickname: String? = null)

/** Accounts that are not in [ids] come after the others. */
@Serializable public data class AccountOrder(val ids: List<String>)

/** What is null stays as it is. The fields mean the same as in [LiveSettings]. */
@Serializable
public data class SettingsChange(
    val syncMinutes: Int? = null,
    val keepLongHistory: Boolean? = null,
    val useResetsMinutes: Int? = null,
)
