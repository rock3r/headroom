package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubUpdate

/** Where this app stands with a hub. */
public sealed interface HubState {
    /**
     * @property notice why the last step led here, when the user must know it.
     * @property address the hub that the [notice] is about, or null.
     */
    public data class NotConnected(val notice: HubNotice? = null, val address: String? = null) :
        HubState

    /** The user has a link. Nothing is contacted before they agree to these addresses. */
    public data class Confirm(val addresses: List<String>) : HubState

    public data class Contacting(val address: String) : HubState

    /**
     * The hub's dashboard shows a number, and the hub checks what the user types here.
     *
     * @property deviceName what the dashboard calls this device.
     * @property endsAt when the hub stops waiting for the number, in seconds since 1970.
     * @property problem what was wrong with the last number, or null.
     * @property isChecking true until the hub has answered.
     */
    public data class EnterNumber(
        val address: String,
        val deviceName: String,
        val endsAt: Long,
        val problem: NumberProblem? = null,
        val isChecking: Boolean = false,
    ) : HubState

    /**
     * This app is not connected.
     *
     * @property address where it tried last.
     * @property hubVersion of a hub that is too old, or null.
     */
    public data class Failed(
        val address: String,
        val reason: HubFailure,
        val hubVersion: String? = null,
    ) : HubState

    /**
     * The hub has accepted this app. That does not mean that it answers now: see [health].
     *
     * @property checkedAt when [health] was true, in seconds since 1970, or null.
     * @property update how far the hub is with updating itself, as the app heard it last. Idle with
     *   a target version means that the version is ready. Null when the hub cannot update itself,
     *   or when it has not said yet.
     * @property outside the public name through which the app reaches the hub now, or null in the
     *   hub's own network. The [address] is always one in that network, and the dashboard opens
     *   only there.
     * @property publicName where the app looks for the hub when it is not at home, or null when it
     *   has learned no such name.
     */
    public data class Connected(
        val address: String,
        val version: String,
        val health: HubHealth,
        val checkedAt: Long? = null,
        val isChecking: Boolean = false,
        val notice: HubNotice? = null,
        val update: HubUpdate? = null,
        val outside: String? = null,
        val publicName: String? = null,
    ) : HubState {
        /** The address that the app uses now. */
        val usedAddress: String
            get() = outside ?: address
    }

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

    /** The user wanted to update the hub, but the hub did not say that it began. */
    UpdateDidNotBegin,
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
        get() = this in setOf(Unreachable, HubTooOld, AppTooOld)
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
