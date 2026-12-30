package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubView
import dev.sebastiano.headroom.hub.protocol.LiveAccount
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.model.AccountState
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map

/**
 * What the hub needs from the user, besides the connection itself.
 *
 * @property isLive whether the hub can take an answer now.
 * @property toCheck the accounts that a device moved to the hub, and whose resets the user has not
 *   looked at yet. The hub uses none of these by itself until then.
 * @property unknown the accounts that only a newer app can show.
 */
public data class HubTasks(
    val isLive: Boolean = false,
    val toCheck: List<AccountState> = emptyList(),
    val unknown: List<LiveAccount> = emptyList(),
)

/** What the hub needs from the user now, and at every change. Without a hub, that is nothing. */
public val HubLive.tasks: Flow<HubTasks>
    get() = view.map { it?.tasks() ?: HubTasks() }.distinctUntilChanged()

public fun HubView.tasks(): HubTasks {
    val accounts = state?.accounts.orEmpty()
    return HubTasks(
        isLive = isLive,
        toCheck =
            accounts.filter { LiveCapability.CONFIRM_RESETS in it.can }.mapNotNull { it.toState() },
        unknown = accounts.filter { it.toState() == null },
    )
}
