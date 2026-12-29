package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.MoveAnswer
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveRequest

/** One step of giving accounts to the hub. Each can be sent again. */
public sealed interface HubMoveRequest {
    /** The app's own name for the move. */
    public val id: String

    /** The hub keeps the accounts, and does nothing with them yet. */
    public data class Prepare(override val id: String, val content: MoveRequest) : HubMoveRequest

    /** Asks where the move is. */
    public data class Look(override val id: String) : HubMoveRequest

    /** The hub takes over all accounts, or none. */
    public data class Commit(override val id: String) : HubMoveRequest

    /** Ends the move, unless it is committed already. */
    public data class Abort(override val id: String) : HubMoveRequest
}

public sealed interface HubMoveAnswer {
    public data class Is(val answer: MoveAnswer) : HubMoveAnswer

    /** The hub has changed nothing. */
    public data class Refused(val refusal: MoveRefusal) : HubMoveAnswer

    /** The hub has no such move of this device. It does not say what another device has. */
    public data object NotThere : HubMoveAnswer
}
