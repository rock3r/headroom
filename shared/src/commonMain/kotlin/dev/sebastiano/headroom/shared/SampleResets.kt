// Example figures are the whole point of this file; naming each one would add nothing.
@file:Suppress("MagicNumber")

package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.ResetTiming
import dev.sebastiano.headroom.model.WindowKind
import kotlin.time.Duration.Companion.days
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.update

/**
 * Made-up resets for three of the demo accounts, the same as the Android app's debug builds give
 * them. Using one takes it away and always works.
 */
internal class SampleResets(now: Instant) {
    private val held = MutableStateFlow(start(now))

    fun addTo(state: AccountState): AccountState =
        state.copy(snapshot = state.snapshot?.copy(resets = held.value[state.account.id]))

    fun provider(onUsed: (accountId: String, scope: ResetScope) -> Unit): ResetProvider =
        object : ResetProvider {
            override suspend fun availability(account: Account): ResetAvailability? =
                held.value[account.id]

            override suspend fun redeem(
                account: Account,
                poolId: String,
                attemptKey: ResetAttemptKey,
            ): RedeemOutcome {
                delay(1_600.milliseconds)
                val pool =
                    held.value[account.id]?.pools?.firstOrNull { it.id == poolId && it.canUseNow }
                        ?: return RedeemOutcome.NoCredit
                use(account.id, pool)
                onUsed(account.id, pool.scope)
                return RedeemOutcome.Success(held.value[account.id]?.total)
            }
        }

    private fun use(accountId: String, used: ResetPool) {
        val left =
            used.copy(available = used.available - 1, expiries = used.expiries.sorted().drop(1))
        held.update { all ->
            val resets = all[accountId] ?: return@update all
            val pools = resets.pools.map { if (it.id == used.id) left else it }
            all + (accountId to resets.copy(pools = pools))
        }
    }

    private fun start(now: Instant): Map<String, ResetAvailability> =
        mapOf(
                "demo-claude" to
                    ResetPool(
                        id = "grant-launch",
                        label = "Launch week",
                        available = 1,
                        total = 2,
                        scope = ResetScope.ofWindows("five_hour", "seven_day"),
                        expiries = listOf(now + 12.days),
                        timing = ResetTiming.AtLimit,
                    ),
                "demo-codex" to
                    ResetPool(
                        id = "codex",
                        label = "Usage limit reset",
                        available = 2,
                        scope = ResetScope.of(WindowKind.Session, WindowKind.Weekly),
                        expiries = listOf(now + 3.days, now + 10.days),
                    ),
                "demo-grok" to
                    ResetPool(
                        id = "grok",
                        label = "Weekly pool reset",
                        available = 1,
                        scope = ResetScope.of(WindowKind.Weekly),
                        expiries = listOf(now + 5.days),
                    ),
            )
            .mapValues { (_, pool) -> ResetAvailability(listOf(pool)) }
}
