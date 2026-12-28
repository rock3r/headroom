package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.model.Provider
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged

/** Giving the accounts of this app to the hub: see [HubMoveUi]. */
public class HeadroomMoves
internal constructor(
    private val mover: AccountMover,
    private val keeper: MoveKeeper,
    private val own: AccountsRepository,
    private val live: HubLive,
    private val scope: CoroutineScope,
) {
    /** Calls [onChange] with where a move is now and at every change, until [Watch.cancel]. */
    public fun watch(onChange: (HubMoveUi) -> Unit): Watch = scope.watch(ui(), onChange)

    /**
     * Gives the accounts with these [accountIds] to the hub. It then removes **all** accounts from
     * this app, so tell the user before which ones do not go to the hub.
     *
     * @param handled the keys that [HeadroomAutoResets.useExpiring] gave back last.
     */
    public fun start(accountIds: Set<String>, handled: List<String>) {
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

    private fun ui(): Flow<HubMoveUi> =
        combine(
                keeper.current,
                own.loadedAccounts(),
                live.view,
                mover.trouble,
                mover.moved,
            ) { move, all, view, trouble, moved ->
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
            name = account.name,
            hubId = receipt.hubId,
            wasOnHub = receipt.hadSignIn,
            isUnsure = receipt.isUnsure,
            keptLinks = receipt.keptLinks.toList(),
        )
}

public enum class HubMoveStep {
    None,
    /** The accounts are still this app's. */
    Sending,
    /** Only the hub knows whose the accounts are. */
    Asking,
    /** The accounts are not this app's any more, and it removes them. */
    Removing,
}

/**
 * Where a move is.
 *
 * @property waiting the accounts of this app that nobody syncs while there is a hub.
 * @property problem why the last move ended without a result, or what is in the way of this one.
 * @property problemAccount the name of the account with the [problem], if it is about one.
 * @property moved the accounts of the last move, since the app started.
 * @property lostProviders the providers whose resets this app does not use, because a hub that
 *   nobody can ask may still use them.
 */
public data class HubMoveUi(
    val step: HubMoveStep,
    val canStart: Boolean,
    val waiting: List<WaitingAccountUi>,
    val problem: HubMoveProblem?,
    val problemAccount: String?,
    val moved: List<MovedAccountUi>,
    val lostProviders: List<String>,
) {
    val canCancel: Boolean
        get() = step == HubMoveStep.Sending

    /** The hub does not say how the move ended. */
    val canGiveUp: Boolean
        get() = step == HubMoveStep.Asking && problem != null
}

public data class WaitingAccountUi(val id: String, val providerId: String, val name: String)

/**
 * @property hubId the account's ID on the hub.
 * @property wasOnHub the hub had it already, and has kept its own sign-in.
 * @property isUnsure the hub does not know if it has it twice, and uses no resets for it.
 * @property keptLinks `zcode` or `cursor`, where the hub had another sign-in and has kept it.
 */
public data class MovedAccountUi(
    val name: String,
    val hubId: String?,
    val wasOnHub: Boolean,
    val isUnsure: Boolean,
    val keptLinks: List<String>,
)
