package dev.sebastiano.headroom.appdata

import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.QuotaRepository
import dev.sebastiano.headroom.model.UsagePoint
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

/**
 * Shows the [real] accounts, or the [demo] accounts while there are no real ones. The UI reads
 * [isDemo] to label demo data clearly. Refreshing demo data waits [simulatedLatency], so the
 * loading indicators are visible as they would be with a real network call.
 */
class DemoModeQuotaRepository(
    private val real: QuotaRepository,
    private val demo: QuotaRepository,
    scope: CoroutineScope,
    private val simulatedLatency: Duration = DEFAULT_LATENCY_MILLIS.milliseconds,
    /** Whether the user has a hub. Its accounts are the real ones, also when it has none yet. */
    private val hasHub: () -> Boolean = { false },
    hubChanges: Flow<Boolean> = flowOf(false),
) : QuotaRepository {
    val isDemo: StateFlow<Boolean> =
        combine(real.accounts, hubChanges) { accounts, _ -> isDemo(accounts) }
            .stateIn(scope, SharingStarted.Eagerly, isDemo(real.accounts.value))

    override val accounts: StateFlow<List<AccountState>> =
        combine(real.accounts, demo.accounts, hubChanges) { real, demo, _ -> pick(real, demo) }
            .stateIn(scope, SharingStarted.Eagerly, pick(real.accounts.value, demo.accounts.value))

    private val loaded = MutableStateFlow(false)

    /**
     * True once the stored accounts have been read and are on show. Before that, an empty list (and
     * so demo data) may only mean "not read yet": the real repository's [QuotaRepository.accounts]
     * starts empty, while [QuotaRepository.current] answers from storage.
     */
    val isLoaded: StateFlow<Boolean> = loaded.asStateFlow()

    init {
        scope.launch {
            val stored = runCatching { real.current() }.getOrDefault(emptyList())
            val ids = stored.map { it.account.id }
            accounts.first { shown -> shown.map { it.account.id }.containsAll(ids) }
            loaded.value = true
        }
    }

    override suspend fun refresh(accountId: String?) {
        if (isDemo(real.accounts.value)) {
            delay(simulatedLatency.inWholeMilliseconds)
            demo.refresh(accountId)
        } else {
            real.refresh(accountId)
        }
    }

    override fun history(accountId: String, windowId: String): Flow<List<UsagePoint>> =
        if (real.accounts.value.any { it.account.id == accountId }) {
            real.history(accountId, windowId)
        } else {
            demo.history(accountId, windowId)
        }

    private fun isDemo(real: List<AccountState>) = real.isEmpty() && !hasHub()

    private fun pick(real: List<AccountState>, demo: List<AccountState>) =
        if (isDemo(real)) demo else real

    private companion object {
        const val DEFAULT_LATENCY_MILLIS = 900L
    }
}
