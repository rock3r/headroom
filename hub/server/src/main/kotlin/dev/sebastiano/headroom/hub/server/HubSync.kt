package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaRepository
import kotlin.time.Clock
import kotlin.time.Duration
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

/**
 * The hub's one scheduler. It syncs every account at the times that [SyncTimes] says. A [period] of
 * null means that only the user asks for new numbers.
 */
internal class HubSync(
    private val accounts: QuotaRepository,
    private val period: Flow<Duration?>,
    private val clock: Clock,
) {
    private val attempts = MutableStateFlow<Map<String, SyncAttempt>>(emptyMap())

    /**
     * Runs until [scope] ends. Each sync has its own job, so a slow one does not hold up others.
     */
    fun start(scope: CoroutineScope): Job = scope.launch {
        combine(accounts.accounts, period, attempts, ::Plan).collectLatest { plan ->
            val (id, time) = plan.next() ?: return@collectLatest
            waitUntil(time)
            // This also makes the next plan, so nothing may suspend after it.
            attempts.update { it + (id to it[id].started(clock.now())) }
            scope.launch { sync(id) }
        }
    }

    private suspend fun sync(accountId: String) {
        var worked = false
        try {
            accounts.refresh(accountId)
            worked = accounts.current().find { it.account.id == accountId }.hasNoTrouble()
        } finally {
            attempts.update { it + (accountId to it[accountId].ended(clock.now(), worked)) }
        }
    }

    /** Looks at the clock often, because a computer that slept does not count that time. */
    private suspend fun waitUntil(time: Instant) {
        while (true) {
            val left = time - clock.now()
            if (!left.isPositive()) return
            delay(minOf(left, LONGEST_WAIT))
        }
    }

    private data class Plan(
        val accounts: List<AccountState>,
        val period: Duration?,
        val attempts: Map<String, SyncAttempt>,
    ) {
        fun next(): Pair<String, Instant>? =
            accounts
                .mapNotNull { state ->
                    val id = state.account.id
                    SyncTimes.next(state, attempts[id], period)?.let { id to it }
                }
                .minByOrNull { it.second }
    }

    private companion object {
        val LONGEST_WAIT: Duration = 1.minutes

        fun SyncAttempt?.started(now: Instant) =
            SyncAttempt(now, isRunning = true, failures = this?.failures ?: 0)

        fun SyncAttempt?.ended(now: Instant, worked: Boolean) =
            SyncAttempt(
                at = this?.at ?: now,
                isRunning = false,
                failures = if (worked) 0 else (this?.failures ?: 0) + 1,
            )

        /** A sign-in that the provider refuses does not get better in 90 seconds. */
        fun AccountState?.hasNoTrouble(): Boolean =
            this == null || lastError == null || lastError == QuotaErrorKind.Auth
    }
}
