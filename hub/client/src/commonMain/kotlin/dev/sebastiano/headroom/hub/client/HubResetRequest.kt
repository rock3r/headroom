package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.LiveAttempt
import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.UseReset

/** Something about one attempt to use a reset. The hub answers when it is over. */
public sealed interface HubResetRequest {
    public val accountId: String
    public val key: String

    /** Sent again with the same [key], it gets the same attempt, and uses no second reset. */
    public data class Use(
        override val accountId: String,
        override val key: String,
        val content: UseReset,
    ) : HubResetRequest

    /** @property action one of those in [LiveAttemptAction]. */
    public data class Settle(
        override val accountId: String,
        override val key: String,
        val action: String,
    ) : HubResetRequest
}

public sealed interface HubResetAnswer {
    public data class Attempt(val attempt: LiveAttempt) : HubResetAnswer

    /** The hub did nothing. */
    public data class Refused(val reason: ResetRefusalReason) : HubResetAnswer
}
