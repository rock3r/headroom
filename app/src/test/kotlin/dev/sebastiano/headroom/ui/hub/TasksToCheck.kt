package dev.sebastiano.headroom.ui.hub

import dev.sebastiano.headroom.hub.accounts.HubTasks
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.ui.FIXED_NOW
import kotlin.time.Duration.Companion.days

private fun account(id: String, provider: Provider, vararg pools: ResetPool) =
    AccountState(
        Account(id, provider, "alex@example.com"),
        QuotaSnapshot(
            provider = provider,
            accountId = id,
            planLabel = null,
            windows = emptyList(),
            fetchedAt = FIXED_NOW,
            resets = ResetAvailability(pools.toList()),
        ),
    )

private fun pool(id: String, label: String, available: Int, status: ResetPoolStatus) =
    ResetPool(
        id = id,
        label = label,
        available = available,
        scope = ResetScope.Unknown,
        expiries = List(available) { FIXED_NOW + (it + 2).days },
        status = status,
    )

/** As long as the real ones, which take two lines. */
internal const val LONG_RESET = "New model launch: one more weekly reset at 12 months' tenure"

/** Two accounts that were moved to the hub. The first one has no spare reset. */
internal val tasksToCheck =
    HubTasks(
        isLive = true,
        toCheck =
            listOf(
                account("a", Provider.Claude),
                account(
                    "b",
                    Provider.Codex,
                    pool("full", "Full reset", 2, ResetPoolStatus.Ready),
                    pool("next", LONG_RESET, 1, ResetPoolStatus.Queued),
                ),
            ),
    )
