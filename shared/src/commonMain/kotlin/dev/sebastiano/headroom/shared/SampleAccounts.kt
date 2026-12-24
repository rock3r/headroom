package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.DemoData
import dev.sebastiano.headroom.model.DemoUsage
import dev.sebastiano.headroom.model.FakeQuotaRepository
import dev.sebastiano.headroom.model.QuotaRepository
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.UsagePoint
import kotlin.time.Duration
import kotlin.time.Duration.Companion.milliseconds
import kotlin.time.Instant
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.datetime.TimeZone

/**
 * The demo accounts, as if the user had signed in to them: they sync, they can be renamed and
 * removed, and a sign-in adds one more. Everything stays in memory, and nothing reaches a provider.
 */
internal class SampleAccounts(
    private val resets: SampleResets,
    private val clock: () -> Instant,
    private val zone: () -> TimeZone,
    private val fake: FakeQuotaRepository =
        FakeQuotaRepository(clock, DemoData.accounts(clock()).map(resets::addTo)),
) : AccountsRepository, QuotaRepository by fake {
    override suspend fun refresh(accountId: String?) {
        fun isMeant(state: AccountState) = accountId == null || state.account.id == accountId
        edit { list -> list.map { if (isMeant(it)) it.copy(isRefreshing = true) else it } }
        delay(SYNC_TIME)
        fake.refresh(accountId)
        edit { list ->
            list.map { state ->
                if (!isMeant(state)) return@map state
                val snapshot = state.snapshot ?: firstSnapshot(state.account)
                resets.addTo(state.copy(snapshot = snapshot, isRefreshing = false))
            }
        }
    }

    /** What a new account of a provider shows: the numbers of that provider's demo account. */
    private fun firstSnapshot(account: Account): QuotaSnapshot? =
        DemoData.manyAccounts(clock())
            .firstOrNull { it.account.provider == account.provider }
            ?.snapshot
            ?.copy(accountId = account.id)

    override fun history(accountId: String, windowId: String): Flow<List<UsagePoint>> =
        accounts.map { list ->
            val snapshot = list.firstOrNull { it.account.id == accountId }?.snapshot
            val window = snapshot?.windows?.firstOrNull { it.id == windowId }
            val peaks = DemoData.resetPeaks(accountId, windowId)
            window?.let { DemoUsage.points(it, peaks, clock(), zone()) }.orEmpty()
        }

    override suspend fun addAccount(account: Account) {
        edit { it + AccountState(account, snapshot = null) }
    }

    override suspend fun storeSnapshot(snapshot: QuotaSnapshot) {
        edit(snapshot.accountId) { it.copy(snapshot = snapshot) }
    }

    override suspend fun removeAccount(accountId: String) {
        edit { list -> list.filterNot { it.account.id == accountId } }
    }

    override suspend fun renameAccount(accountId: String, nickname: String?) {
        val name = nickname?.trim()?.ifEmpty { null }
        edit(accountId) { it.copy(account = it.account.copy(nickname = name)) }
    }

    override suspend fun relabelAccount(accountId: String, label: String) {
        edit(accountId) { it.copy(account = it.account.copy(label = label)) }
    }

    override suspend fun reorderAccounts(orderedIds: List<String>) {
        edit { list ->
            // An account that is not named keeps its place after the others.
            list.sortedBy { state ->
                orderedIds.indexOf(state.account.id).takeIf { it >= 0 } ?: orderedIds.size
            }
        }
    }

    private fun edit(accountId: String, change: (AccountState) -> AccountState) {
        edit { list -> list.map { if (it.account.id == accountId) change(it) else it } }
    }

    private fun edit(change: (List<AccountState>) -> List<AccountState>) {
        fake.set(change(fake.accounts.value))
    }

    /** The provider of the resets, which empties the limits that a used one covers. */
    val resetProvider: ResetProvider = resets.provider(fake::resetOnServer)

    private companion object {
        /** About as long as a real sync takes. */
        val SYNC_TIME: Duration = 900.milliseconds
    }
}
