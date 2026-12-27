package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.Serializable

/**
 * The hub's answer to the first call on every connection. Its fields never change; see
 * [HubProtocol].
 *
 * @property hubId stays the same for the whole life of a hub.
 * @property canUpdate if the hub can install a new version by itself.
 */
@Serializable
public data class HubHello(
    val product: String,
    val hubId: String,
    val hubVersion: String,
    val protocol: ProtocolVersion,
    val canUpdate: Boolean,
) {
    /**
     * Decides if an app can talk to this hub. An app must do this before it sends its token.
     *
     * @param needed the app's major version, and the lowest minor version that it can work with.
     * @param pairedHubId the hub that the app has paired with, or null before pairing.
     */
    public fun check(needed: ProtocolVersion, pairedHubId: String?): HelloCheck =
        when {
            product != HubProtocol.PRODUCT -> HelloCheck.NotAHub
            pairedHubId != null && hubId != pairedHubId -> HelloCheck.OtherHub
            protocol.major > needed.major -> HelloCheck.AppTooOld
            protocol.major < needed.major || protocol.minor < needed.minor -> HelloCheck.HubTooOld
            else -> HelloCheck.Compatible
        }
}

/** What an app does after a [HubHello]. */
public enum class HelloCheck {
    Compatible,

    /** Refuse, and offer to update the hub. */
    HubTooOld,

    /** Refuse, and ask the user to update the app. */
    AppTooOld,

    /** Refuse: the hub at this address is not the one that the app has paired with. */
    OtherHub,

    /** Refuse: something else answers at this address. */
    NotAHub,
}
