package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetEvent
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetProvider
import dev.sebastiano.headroom.model.ResetSettling
import dev.sebastiano.headroom.model.UsagePoint
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.withContext

/**
 * The accounts of the hub while there is one, and the app's [own] ones without it. The own ones
 * then wait: nothing syncs them. Any thread can call it.
 *
 * @param scope the one of the connection to the hub.
 * @param moves the accounts that are being removed after a move do not show any more.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class HubOrOwnAccounts(
    private val own: AccountsRepository,
    private val hub: HubAccounts,
    scope: CoroutineScope,
    private val moves: MoveKeeper = MoveKeeper(),
) : AccountsRepository {
    private val context = scope.coroutineContext.minusKey(Job)

    private val now: AccountsRepository
        get() = if (hub.isOn) hub else own

    override val accounts: StateFlow<List<AccountState>> =
        hub.isOnFlow
            .flatMapLatest { isHub -> if (isHub) hub.accounts else staying() }
            .stateIn(
                scope,
                SharingStarted.Eagerly,
                now.accounts.value.without(moves.current.value?.removing.orEmpty()),
            )

    private fun staying(): Flow<List<AccountState>> =
        combine(own.accounts, moves.current) { accounts, move ->
            accounts.without(move?.removing.orEmpty())
        }

    override suspend fun current(): List<AccountState> = now.current()

    /** An app that does not follow the hub reads what the hub has, and does not make it sync. */
    override suspend fun refresh(accountId: String?) {
        when {
            !hub.isOn -> own.refresh(accountId)
            hub.isLive || hub.isFollowing -> onHub { refresh(accountId) }
            else -> onHub { catchUp() }
        }
    }

    override fun history(accountId: String, windowId: String): Flow<List<UsagePoint>> =
        hub.isOnFlow.flatMapLatest { isHub ->
            if (isHub) hub.history(accountId, windowId).flowOn(context)
            else own.history(accountId, windowId)
        }

    override suspend fun removeAccount(accountId: String) {
        change { removeAccount(accountId) }
    }

    override suspend fun renameAccount(accountId: String, nickname: String?) {
        change { renameAccount(accountId, nickname) }
    }

    override suspend fun reorderAccounts(orderedIds: List<String>) {
        change { reorderAccounts(orderedIds) }
    }

    override suspend fun addAccount(account: Account) {
        change { addAccount(account) }
    }

    override suspend fun storeSnapshot(snapshot: QuotaSnapshot) {
        change { storeSnapshot(snapshot) }
    }

    override suspend fun relabelAccount(accountId: String, label: String) {
        change { relabelAccount(accountId, label) }
    }

    private suspend fun change(what: suspend AccountsRepository.() -> Unit) {
        if (hub.isOn) onHub(what) else own.what()
    }

    private suspend fun onHub(what: suspend HubAccounts.() -> Unit) {
        withContext(context) { hub.what() }
    }
}

/**
 * The resets of the accounts that the app shows: those of the hub, or its [own] ones. A reset of a
 * hub needs [forSheet], because only a sheet knows which numbers the user saw.
 */
public class HubOrOwnResets(private val own: ResetProvider, private val hub: HubAccounts) :
    ResetProvider {
    private fun of(account: Account): ResetProvider =
        if (hub.isOn) hub.resetsOf(account.id) else own

    override fun forSheet(account: Account, shown: ResetAvailability): ResetProvider =
        if (hub.isOn) hub.resetsOf(account.id, shown) else own.forSheet(account, shown)

    override suspend fun availability(account: Account): ResetAvailability? =
        of(account).availability(account)

    override suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome =
        if (hub.isOn) RedeemOutcome.Failed(QuotaErrorKind.Unknown)
        else own.redeem(account, poolId, attemptKey)

    override fun openAttempt(account: Account): ResetAttempt? = of(account).openAttempt(account)

    override fun settling(account: Account): ResetSettling = of(account).settling(account)

    override fun doubtfulUse(account: Account, poolId: String): Instant? =
        of(account).doubtfulUse(account, poolId)

    override fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) {
        of(account).closeAttempt(account, attemptKey)
    }

    override suspend fun check(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome = of(account).check(account, poolId, attemptKey)

    override suspend fun askForMore(account: Account): AskOutcome = of(account).askForMore(account)
}

/**
 * The app's [own] log of resets. It waits while there is a hub, which does not send its log yet.
 */
@OptIn(ExperimentalCoroutinesApi::class)
public class HubOrOwnEvents(private val own: ResetEventLog, private val hub: HubAccounts) :
    ResetEventLog {
    override fun events(since: Instant): Flow<List<ResetEvent>> =
        hub.isOnFlow.flatMapLatest { isHub ->
            if (isHub) flowOf(emptyList()) else own.events(since)
        }

    override suspend fun redeemed(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
        attemptedAt: Instant?,
    ) {
        if (!hub.isOn) own.redeemed(account, poolId, attemptKey, attemptedAt)
    }
}
