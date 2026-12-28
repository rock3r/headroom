package dev.sebastiano.headroom.hub.protocol

import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.descriptors.PrimitiveKind
import kotlinx.serialization.descriptors.PrimitiveSerialDescriptor
import kotlinx.serialization.descriptors.SerialDescriptor
import kotlinx.serialization.encoding.Decoder
import kotlinx.serialization.encoding.Encoder

/** Why a sync failed. An older app reads a reason that it does not know as [Unknown]. */
@Serializable(with = LiveErrorSerializer::class)
public enum class LiveError(internal val wireName: String) {
    SignIn("signIn"),
    Access("access"),
    RateLimited("rateLimited"),
    Network("network"),
    Unreadable("unreadable"),
    Unknown("unknown"),
}

/** How long a limit lasts. An older app reads a kind that it does not know as [Other]. */
@Serializable(with = LiveWindowKindSerializer::class)
public enum class LiveWindowKind(internal val wireName: String) {
    Session("session"),
    Daily("daily"),
    Weekly("weekly"),
    Monthly("monthly"),
    Credit("credit"),
    Other("other"),
}

/**
 * If a reset can be used now. An older app reads a state that it does not know as [NotUsableYet],
 * so that it offers no reset by mistake.
 */
@Serializable(with = LiveResetStatusSerializer::class)
public enum class LiveResetStatus(internal val wireName: String) {
    Ready("ready"),
    WaitingForLimit("waitingForLimit"),
    Queued("queued"),
    Paused("paused"),
    NotUsableYet("notUsableYet"),
}

/** When a reset may be used. An older app reads a time that it does not know as [Unknown]. */
@Serializable(with = LiveResetTimingSerializer::class)
public enum class LiveResetTiming(internal val wireName: String) {
    AtLimit("atLimit"),
    AnyTime("anyTime"),
    Unknown("unknown"),
}

internal object LiveErrorSerializer :
    KSerializer<LiveError> by named(
        "LiveError",
        LiveError.entries,
        LiveError.Unknown,
        { it.wireName },
    )

internal object LiveWindowKindSerializer :
    KSerializer<LiveWindowKind> by named(
        "LiveWindowKind",
        LiveWindowKind.entries,
        LiveWindowKind.Other,
        { it.wireName },
    )

internal object LiveResetStatusSerializer :
    KSerializer<LiveResetStatus> by named(
        "LiveResetStatus",
        LiveResetStatus.entries,
        LiveResetStatus.NotUsableYet,
        { it.wireName },
    )

internal object LiveResetTimingSerializer :
    KSerializer<LiveResetTiming> by named(
        "LiveResetTiming",
        LiveResetTiming.entries,
        LiveResetTiming.Unknown,
        { it.wireName },
    )

/** Reads a name that a later version added as [other]. */
internal fun <T : Enum<T>> named(
    type: String,
    entries: List<T>,
    other: T,
    name: (T) -> String,
): KSerializer<T> =
    object : KSerializer<T> {
        override val descriptor: SerialDescriptor =
            PrimitiveSerialDescriptor(type, PrimitiveKind.STRING)

        override fun serialize(encoder: Encoder, value: T) = encoder.encodeString(name(value))

        override fun deserialize(decoder: Decoder): T {
            val text = decoder.decodeString()
            return entries.firstOrNull { name(it) == text } ?: other
        }
    }
