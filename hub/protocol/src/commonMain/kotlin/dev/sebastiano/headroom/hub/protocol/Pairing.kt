package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.SerialName
import kotlinx.serialization.Serializable
import okio.ByteString.Companion.encodeUtf8

/** The addresses for pairing and for a paired device. */
public object HubDevicePaths {
    /** `POST` a [PairRequest], without a sign-in: a [PairAnswer], or `403` with a [PairRefused]. */
    public const val PAIR: String = "/v1/pair"

    /** `GET` for a [HubDevice], `DELETE` to leave the hub. Both need the device token. */
    public const val DEVICE: String = "/v1/device"
}

/** @property nonce 128 random bits from the app, as small hex digits. They are not a secret. */
@Serializable
public data class PairRequest(val code: String, val deviceName: String, val nonce: String) {
    override fun toString(): String = "PairRequest(deviceName=$deviceName)"
}

/**
 * The device exists now, but can only ask for its state, or leave.
 *
 * @property token what the device signs in with from now on.
 * @property secondsToApprove after this time without approval, the hub forgets the device.
 */
@Serializable
public data class PairAnswer(val token: String, val secondsToApprove: Int) {
    override fun toString(): String = "PairAnswer(secondsToApprove=$secondsToApprove)"
}

/** What the hub knows about the device that asks. */
@Serializable public data class HubDevice(val name: String, val approved: Boolean)

@Serializable public data class PairRefused(val reason: PairRefusal = PairRefusal.UnknownCode)

/** Why a hub did not take a code. A later hub can add a reason, which counts as [UnknownCode]. */
@Serializable
public enum class PairRefusal {
    @SerialName("unknown") UnknownCode,
    @SerialName("expired") ExpiredCode,
    @SerialName("used") UsedCode,
}

/**
 * The six digits that the dashboard shows and that the user types into the app. They are the same
 * only when both sides mean the same hub, certificate, code and app.
 */
public fun pairingNumber(hubId: String, fingerprint: String, code: String, nonce: String): String {
    val hash =
        listOf("headroom-pairing-1", hubId, fingerprint, code, nonce)
            .joinToString("\n")
            .encodeUtf8()
            .sha256()
    val start =
        (0 until Long.SIZE_BYTES).fold(0L) { sum, i ->
            (sum shl Byte.SIZE_BITS) or (hash[i].toLong() and BYTE)
        }
    return ((start ushr 1) % NUMBERS).toString().padStart(PAIRING_DIGITS, '0')
}

private const val BYTE = 0xFFL
private const val NUMBERS = 1_000_000L

/** How many digits a [pairingNumber] has. */
public const val PAIRING_DIGITS: Int = 6
