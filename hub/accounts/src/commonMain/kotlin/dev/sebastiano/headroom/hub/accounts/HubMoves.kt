package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.auth.markFor
import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubMoveStep
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.hub.client.MovedAccountUi
import dev.sebastiano.headroom.hub.client.MovingAccountUi
import dev.sebastiano.headroom.hub.client.WaitingAccountUi
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.displayName
import kotlin.time.Clock
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.mapLatest
import kotlinx.coroutines.flow.onStart
import kotlinx.io.IOException

/**
 * What a move needs of the app.
 *
 * @property accounts all of the app's own accounts, also those that are being removed.
 * @property onNewIds what else follows an account to its new ID, from the old one to the hub's. It
 *   can come more than once for the same accounts.
 * @property signOut deletes the sign-ins and the data of an account. It throws a
 *   [kotlinx.io.IOException] when it cannot.
 */
public class MoverParts(
    internal val accounts: AccountsRepository,
    internal val records: AccountRecords,
    internal val alerts: AlertPreferences,
    internal val clock: () -> Instant = Clock.System::now,
    internal val compute: CoroutineDispatcher = Dispatchers.Default,
    internal val onNewIds: suspend (Map<String, String>) -> Unit = {},
    internal val signOut: suspend (accountId: String) -> Unit,
)

/**
 * Giving the accounts of this app to the hub: see [HubMoveUi]. Call it from the thread of the
 * scope.
 */
public class HubMoves(
    private val keeper: MoveKeeper,
    private val parts: MoverParts,
    private val live: HubLive,
    scope: CoroutineScope,
) {
    private val mover = AccountMover(keeper, parts, live, scope)

    /** Where a move is now. */
    public val state: Flow<HubMoveUi> = ui()

    /**
     * Whether the user can leave the hub. While accounts are on their way, only this hub can say
     * whose they are.
     */
    public val canLeaveHub: Boolean
        get() = !keeper.current.value.isUnderway

    /**
     * Gives the accounts with these [accountIds] to the hub. It then removes **all** accounts from
     * this app, so tell the user before which ones do not go to the hub.
     *
     * @param handled the keys of the resets that automatic use has dealt with, for good or bad.
     */
    public fun start(accountIds: Set<String>, handled: List<String> = emptyList()) {
        mover.start(accountIds, handled)
    }

    /** Works only while [HubMoveUi.canCancel]. All accounts stay in this app. */
    public fun cancel() {
        mover.cancel()
    }

    /** Works while something is in the way, for example a locked Keychain. */
    public fun tryAgain() {
        mover.tryAgain()
    }

    /**
     * Works only while [HubMoveUi.canGiveUp]. This app deletes the sign-ins of the accounts that
     * were on their way, and the user has to sign in again.
     */
    public fun giveUp() {
        mover.giveUp()
    }

    /** The user is sure that the hub of a lost move will never run again. */
    public fun confirmHubIsOff() {
        mover.forgetLost()
    }

    /** The user has read [HubMoveUi.moved]. */
    public fun forgetResult() {
        mover.moved.value = emptyList()
    }

    /** The waiting accounts, with the IDs of those that the hub has already. */
    @OptIn(ExperimentalCoroutinesApi::class)
    private fun waiting(): Flow<Pair<List<AccountState>, Set<String>>> {
        val marks =
            live.view.map { view -> view?.state?.accounts.orEmpty().mapNotNull { it.mark }.toSet() }
        val ids = parts.accounts.loadedAccounts().map { all -> all.map { it.account.id } }
        val known =
            combine(ids.distinctUntilChanged(), marks.distinctUntilChanged(), ::Pair)
                .mapLatest { (mine, onHub) ->
                    // An older hub sends no marks. Then there is no reason to read a sign-in.
                    if (onHub.isEmpty()) emptySet() else mine.filter { markOf(it) in onHub }.toSet()
                }
                .flowOn(parts.compute)
                .onStart { emit(emptySet()) }
        return combine(parts.accounts.loadedAccounts(), known, ::Pair)
    }

    /** An account that nobody can read now counts as new. The move then says what is wrong. */
    private suspend fun markOf(accountId: String): String? =
        try {
            live.pairedHubId?.let { parts.records.signInQuietly(accountId)?.markFor(it) }
        } catch (_: IOException) {
            null
        }

    private fun ui(): Flow<HubMoveUi> =
        combine(
                keeper.current,
                waiting(),
                live.view,
                mover.trouble,
                mover.moved,
            ) { move, (all, known), view, trouble, moved ->
                val accounts = all.without(move?.removing.orEmpty())
                HubMoveUi(
                    step = move.step,
                    canStart = mover.canMove && !move.closesGate && accounts.isNotEmpty(),
                    waiting =
                        if (view == null) emptyList()
                        else
                            accounts.map {
                                WaitingAccountUi(
                                    it.account.id,
                                    it.account.provider.id,
                                    it.displayName(accounts),
                                    isOnHub = it.account.id in known,
                                )
                            },
                    problem = trouble?.problem,
                    problemAccount =
                        move?.moving?.find { it.id == trouble?.accountId }?.name
                            ?: accounts
                                .find { it.account.id == trouble?.accountId }
                                ?.displayName(accounts),
                    moved = moved.map { it.toUi() },
                    lostProviders =
                        move
                            ?.lost
                            .orEmpty()
                            .flatMap { it.providers }
                            .distinct()
                            .map { Provider.fromId(it)?.displayName ?: it },
                    moving =
                        if (move.step == HubMoveStep.None) emptyList()
                        else move?.moving.orEmpty().map { MovingAccountUi(it.provider, it.name) },
                )
            }
            .distinctUntilChanged()

    private val SavedMove?.step: HubMoveStep
        get() =
            when (this?.phase) {
                MovePhase.Preparing -> HubMoveStep.Sending
                MovePhase.CommitPending -> HubMoveStep.Asking
                MovePhase.Cleanup -> HubMoveStep.Removing
                MovePhase.Cancelled,
                MovePhase.Over,
                null -> HubMoveStep.None
            }

    private fun Moved.toUi() =
        MovedAccountUi(
            providerId = account.provider,
            name = account.name,
            hubId = receipt.hubId,
            wasOnHub = receipt.hadSignIn,
            isUnsure = receipt.isUnsure,
            keptLinks = receipt.keptLinks.toList(),
        )
}
