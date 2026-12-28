package dev.sebastiano.headroom.hub.client

import dev.sebastiano.headroom.hub.protocol.SettingsChange

/** Something that the user wants the hub to do. The result comes with the next live state. */
public sealed interface HubRequest {
    /** @property accountId the account to sync, or null for all. */
    public data class Refresh(val accountId: String?) : HubRequest

    /** @property nickname an empty one removes the name. */
    public data class Rename(val accountId: String, val nickname: String) : HubRequest

    public data class Remove(val accountId: String) : HubRequest

    public data class Sort(val accountIds: List<String>) : HubRequest

    /** The user has looked at the resets of an account that an app moved to the hub. */
    public data class ConfirmResets(val accountId: String) : HubRequest

    public data class Settings(val change: SettingsChange) : HubRequest
}
