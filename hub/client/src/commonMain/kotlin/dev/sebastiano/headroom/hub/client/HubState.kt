package dev.sebastiano.headroom.hub.client

/** Where this app stands with a hub. */
public sealed interface HubState {
    /** @property notice why the last step led here, when the user must know it. */
    public data class NotConnected(val notice: HubNotice? = null) : HubState

    /** The user has a link. Nothing is contacted before they agree to these addresses. */
    public data class Confirm(val addresses: List<String>) : HubState

    public data class Contacting(val address: String) : HubState

    /**
     * The hub's dashboard shows a number, and the hub checks what the user types here.
     *
     * @property deviceName what the dashboard calls this device.
     * @property problem what was wrong with the last number, or null.
     * @property isChecking true until the hub has answered.
     */
    public data class EnterNumber(
        val address: String,
        val deviceName: String,
        val problem: NumberProblem? = null,
        val isChecking: Boolean = false,
    ) : HubState

    /** This app is not connected. @property address where it tried last. */
    public data class Failed(val address: String, val reason: HubFailure) : HubState

    /** The hub has accepted this app. That does not mean that it answers now: see [health]. */
    public data class Connected(
        val address: String,
        val version: String,
        val health: HubHealth,
        val isChecking: Boolean = false,
        val notice: HubNotice? = null,
    ) : HubState

    public data object Leaving : HubState
}

public enum class NumberProblem {
    Wrong,

    /** Another wrong number ends the pairing. */
    WrongWithOneTryLeft,

    /** The hub did not answer. The same number can still be right. */
    NoAnswer,
}

public enum class HubNotice {
    /** The text that the user pasted is not a pairing link. */
    NotALink,

    /** The app has left, but the hub does not know it. The user must remove it in the dashboard. */
    RemoveInDashboard,

    /** A link was opened, but this app has a hub already. */
    AlreadyConnected,

    /** The device's safe storage did not let go of the hub. */
    CouldNotForget,
}

/** Why a pairing ended. */
public enum class HubFailure {
    /** Nothing answered, or something stands in between. */
    Unreachable,

    /** Another certificate than the one in the link. */
    OtherCertificate,

    /** Something answered, but it is not the hub from the link. */
    OtherHub,
    HubTooOld,
    AppTooOld,
    LinkUnknown,
    LinkExpired,
    LinkUsed,

    /** The number was wrong three times. */
    WrongNumber,

    /** Somebody selected "Refuse" in the dashboard. */
    Refused,

    /** The right number did not come in time. */
    TooLate,

    /** The device's safe storage did not take the token. */
    CouldNotSave;

    /** True when the same link can still work. */
    public val canTryAgain: Boolean
        get() = this in setOf(Unreachable, OtherCertificate, OtherHub, HubTooOld, AppTooOld)
}

public enum class HubHealth {
    /** Not asked yet. */
    Unknown,
    Fine,
    Unreachable,
    OtherCertificate,
    OtherHub,
    HubTooOld,
    AppTooOld,

    /** The hub does not know this device any more. */
    Removed;

    /** True when only a new pairing helps. */
    public val needsNewLink: Boolean
        get() = this in setOf(OtherCertificate, OtherHub, Removed)
}
