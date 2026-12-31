package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What an app and a hub of any age agree on. None of the names here may ever change, because an app
 * needs them to recognise and update a hub that is much older than itself.
 */
public object HubProtocol {
    /** What [HubHello.product] says, so that an app does not take another server for a hub. */
    public const val PRODUCT: String = "headroom-hub"

    /** `GET`, without a sign-in: a [HubHello]. */
    public const val HELLO_PATH: String = "/hello"

    /** `GET` for a [HubUpdate], `POST` to start one. Both need a device token. */
    public const val UPDATE_PATH: String = "/update"

    /**
     * Each answer of a hub has this header with [HubHello.hubId]. Between an app and a hub outside
     * of its network, others can answer too, and their `401` does not come from the hub.
     */
    public const val HUB_HEADER: String = "Headroom-Hub"

    /** The version that this code speaks. */
    public val VERSION: ProtocolVersion = ProtocolVersion(major = 1, minor = 0)
}

/**
 * A minor version can only add things. Removing something, or changing what it means, needs a new
 * major version.
 */
@Serializable public data class ProtocolVersion(val major: Int, val minor: Int)

/**
 * The JSON of every message: both sides ignore what they do not know, and leave out what is null. A
 * value that a later version added to a list becomes the default one.
 */
public val HubJson: Json = Json {
    ignoreUnknownKeys = true
    explicitNulls = false
    coerceInputValues = true
    encodeDefaults = true
}
