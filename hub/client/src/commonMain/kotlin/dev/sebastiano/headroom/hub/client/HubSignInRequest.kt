package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.SignInChoice
import dev.sebastiano.headroom.hub.protocol.SignInRequest

/** One step of a sign-in to a provider that this app does for the hub. */
public sealed interface HubSignInRequest {
    public data class Start(val request: SignInRequest) : HubSignInRequest

    public data class Look(val id: String) : HubSignInRequest

    /** @property text what the user brought back. It is a secret, so it is not in [toString]. */
    public data class Prove(val id: String, val text: String) : HubSignInRequest {
        override fun toString(): String = "Prove(id=$id)"
    }

    public data class Choose(val id: String, val choice: SignInChoice) : HubSignInRequest

    public data class End(val id: String) : HubSignInRequest
}
