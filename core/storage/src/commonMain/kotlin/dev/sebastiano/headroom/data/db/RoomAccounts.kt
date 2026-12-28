package dev.sebastiano.headroom.data.db

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.HistoryRetention
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.model.ResetEventLog
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope

/**
 * The accounts in a Room database that has these tables next to its own, as Headroom Hub's does.
 * [fetch] reads one account's quotas when it is refreshed. The apps use `HeadroomStorage` instead.
 */
public fun roomAccounts(
    quotas: QuotaDao,
    order: AccountOrderDao,
    fetch: suspend (Account) -> QuotaResult,
    clock: () -> Instant,
    scope: CoroutineScope,
    retention: suspend () -> HistoryRetention = { HistoryRetention.LongTerm },
): AccountsRepository = RoomQuotaRepository(quotas, order, fetch, clock, scope, retention)

/** The reset history in such a database. */
public fun roomResetEvents(quotas: QuotaDao, clock: () -> Instant): ResetEventLog =
    RoomResetEventLog(quotas, clock)
