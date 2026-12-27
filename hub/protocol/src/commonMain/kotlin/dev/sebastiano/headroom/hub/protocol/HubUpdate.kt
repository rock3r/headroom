package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** How far the hub is with updating itself. Its fields never change; see [HubProtocol]. */
@Serializable
public data class HubUpdate(
    val state: HubUpdateState,
    val targetVersion: String? = null,
    val message: String? = null,
)

/** The states of an update. A later hub can add one, which an older app reads as [Unknown]. */
@Serializable(with = HubUpdateStateSerializer::class)
public enum class HubUpdateState(internal val wireName: String) {
    Idle("idle"),
    Downloading("downloading"),

    /** The new version is ready, and the hub waits for its running work to end. */
    Waiting("waiting"),
    Restarting("restarting"),
    Failed("failed"),
    Unknown("unknown");

    /** An unknown state counts as in progress, so that an app waits and does not start another. */
    public val isInProgress: Boolean
        get() = this != Idle && this != Failed
}

internal object HubUpdateStateSerializer : KSerializer<HubUpdateState> {
    override val descriptor: SerialDescriptor =
        PrimitiveSerialDescriptor("HubUpdateState", PrimitiveKind.STRING)

    override fun serialize(encoder: Encoder, value: HubUpdateState): Unit =
        encoder.encodeString(value.wireName)

    override fun deserialize(decoder: Decoder): HubUpdateState {
        val name = decoder.decodeString()
        return HubUpdateState.entries.firstOrNull { it.wireName == name } ?: HubUpdateState.Unknown
    }
}
