package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable

/** The addresses for pairing and for a paired device. */
public object HubDevicePaths {
    /** `POST` a [PairRequest], without a sign-in: a [PairAnswer], or `403` with a [PairRefused]. */
    public const val PAIR: String = "/v1/pair"

    /** `GET` for a [HubDevice], `DELETE` to leave the hub. Both need the device token. */
    public const val DEVICE: String = "/v1/device"

    /** `POST` a [NumberRequest] with the device token: a [NumberAnswer]. */
    public const val NUMBER: String = "/v1/device/number"
}

/**
 * @property readOnly whether this device only shows things. The hub then refuses all changes from
 *   it, until the user allows them in the dashboard. A small display should ask for this, because
 *   somebody who has it may be able to read its token.
 */
@Serializable
public data class PairRequest(
    val code: String,
    val deviceName: String,
    val readOnly: Boolean = false,
) {
    override fun toString(): String = "PairRequest(deviceName=$deviceName)"
}

/**
 * The device exists now, but it can only send the number from the dashboard, ask for its state, or
 * leave.
 *
 * @property token what the device signs in with from now on.
 * @property deviceName what the dashboard calls the device. Another device can have the wanted
 *   name.
 * @property secondsToConfirm after this time without the number, the hub forgets the device.
 */
@Serializable
public data class PairAnswer(
    val token: String,
    val deviceName: String,
    val secondsToConfirm: Int,
) {
    override fun toString(): String = "PairAnswer(deviceName=$deviceName)"
}

/** The digits that the user read in the dashboard and typed into the app. */
@Serializable
public data class NumberRequest(val number: String) {
    override fun toString(): String = "NumberRequest"
}

/**
 * @property correct true when the device is paired now.
 * @property triesLeft when it is 0 after a wrong number, the hub has forgotten the device.
 */
@Serializable public data class NumberAnswer(val correct: Boolean, val triesLeft: Int)

/**
 * What the hub knows about the device that asks.
 *
 * @property readOnly whether the hub refuses all changes from it. The user can change this in the
 *   dashboard at any time.
 * @property outside how a paired device reaches the hub from other networks, or null when it
 *   cannot.
 */
@Serializable
public data class HubDevice(
    val name: String,
    val paired: Boolean,
    val readOnly: Boolean = false,
    val outside: OutsideAccess? = null,
)

@Serializable public data class PairRefused(val reason: PairRefusal = PairRefusal.UnknownCode)

/** Why a hub did not take a code. A later hub can add a reason, which counts as [UnknownCode]. */
@Serializable
public enum class PairRefusal {
    @SerialName("unknown") UnknownCode,
    @SerialName("expired") ExpiredCode,
    @SerialName("used") UsedCode,
}

/**
 * How many digits the dashboard shows. The hub chooses them by chance and never sends them to the
 * device, so an app that has only the link cannot know them.
 */
public const val PAIRING_DIGITS: Int = 6
