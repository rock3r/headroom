package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.HubAddress
import dev.sebastiano.headroom.hub.protocol.HubJson
import dev.sebastiano.headroom.hub.protocol.OutsideAccess
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException

/** One text, kept safe by the platform. It contains the device token. */
public interface HubMemory {
    public fun load(): String?

    /** @return false when the text could not be stored. */
    public fun save(text: String): Boolean

    /** @return false when the text is still there. */
    public fun clear(): Boolean
}

/** The hub that this app has paired with. */
@Serializable
internal data class SavedHub(
    val hubId: String,
    /** The one that answered last comes first. */
    val addresses: List<HubAddress>,
    val fingerprint: String,
    val token: String,
    val version: String,
    val outside: OutsideAccess? = null,
) {
    /** Without the tokens. */
    override fun toString(): String = "SavedHub(hubId=$hubId, addresses=$addresses)"
}

internal fun HubMemory.read(): SavedHub? =
    load()?.let { text ->
        try {
            HubJson.decodeFromString<SavedHub>(text).takeIf { it.addresses.isNotEmpty() }
        } catch (_: SerializationException) {
            // Nobody can use it, so the user connects again.
            null
        }
    }

internal fun HubMemory.write(hub: SavedHub): Boolean = save(HubJson.encodeToString(hub))
