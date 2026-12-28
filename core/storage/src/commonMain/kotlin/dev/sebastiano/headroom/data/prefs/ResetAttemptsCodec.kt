package dev.sebastiano.headroom.data.prefs

import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptState
import dev.sebastiano.headroom.model.ResetTarget
import kotlin.time.Instant
import kotlinx.serialization.Serializable
import kotlinx.serialization.SerializationException
import kotlinx.serialization.json.Json

/** The reset attempts as JSON, the same on every platform. It holds ids and times, no token. */
public object ResetAttemptsCodec {
    private val json = Json { ignoreUnknownKeys = true }

    public fun encode(attempts: List<ResetAttempt>): String =
        json.encodeToString(attempts.map(::StoredAttempt))

    /** Text that cannot be read gives no attempts. */
    public fun decode(text: String): List<ResetAttempt> = read(text).orEmpty()

    public fun canDecode(text: String): Boolean = read(text) != null

    private fun read(text: String): List<ResetAttempt>? =
        try {
            json.decodeFromString<List<StoredAttempt>>(text).map(StoredAttempt::toDomain)
        } catch (_: SerializationException) {
            null
        } catch (_: IllegalArgumentException) {
            null
        }

    /** Headroom 1.6 and older saved only the first four fields. */
    @Serializable
    private data class StoredAttempt(
        val accountId: String,
        val poolId: String,
        val key: String,
        val atEpochMs: Long,
        val target: StoredTarget? = null,
        val state: String? = null,
        val isAutomatic: Boolean = false,
    ) {
        constructor(
            attempt: ResetAttempt,
        ) : this(
            attempt.accountId,
            attempt.poolId,
            attempt.key,
            attempt.at.toEpochMilliseconds(),
            attempt.target?.let {
                StoredTarget(it.id, it.expiresAt?.toEpochMilliseconds(), it.availableBefore)
            },
            attempt.state.name,
            attempt.isAutomatic,
        )

        fun toDomain() =
            ResetAttempt(
                accountId,
                poolId,
                key,
                Instant.fromEpochMilliseconds(atEpochMs),
                target?.let {
                    ResetTarget(
                        it.id,
                        it.expiresAtEpochMs?.let(Instant::fromEpochMilliseconds),
                        it.availableBefore,
                    )
                },
                // An attempt in a state this version does not know may have used its reset.
                ResetAttemptState.entries.firstOrNull { it.name == state }
                    ?: ResetAttemptState.Open,
                isAutomatic,
            )
    }

    @Serializable
    private data class StoredTarget(
        val id: String,
        val expiresAtEpochMs: Long? = null,
        val availableBefore: Int? = null,
    )
}
