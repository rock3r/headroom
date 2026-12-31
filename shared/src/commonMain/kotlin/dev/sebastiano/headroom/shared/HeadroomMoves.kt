package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.accounts.HubMoves
import dev.sebastiano.headroom.hub.client.HubMoveUi
import kotlinx.coroutines.CoroutineScope

/** Giving the accounts of this app to the hub: see [HubMoveUi]. */
public class HeadroomMoves
internal constructor(private val moves: HubMoves, private val scope: CoroutineScope) {
    /** Calls [onChange] with where a move is now and at every change, until [Watch.cancel]. */
    public fun watch(onChange: (HubMoveUi) -> Unit): Watch = scope.watch(moves.state, onChange)

    /**
     * Gives the accounts with these [accountIds] to the hub. It then removes **all** accounts from
     * this app, so tell the user before which ones do not go to the hub.
     *
     * @param handled the keys that [HeadroomAutoResets.useExpiring] gave back last.
     */
    public fun start(accountIds: Set<String>, handled: List<String>) {
        moves.start(accountIds, handled)
    }

    /** Works only while [HubMoveUi.canCancel]. All accounts stay in this app. */
    public fun cancel() {
        moves.cancel()
    }

    /** Works while something is in the way, for example a locked Keychain. */
    public fun tryAgain() {
        moves.tryAgain()
    }

    /**
     * Works only while [HubMoveUi.canGiveUp]. This app deletes the sign-ins of the accounts that
     * were on their way, and the user has to sign in again.
     */
    public fun giveUp() {
        moves.giveUp()
    }

    /** The user has read how the move ended: see [HubMoveUi.isDone]. */
    public fun forgetResult() {
        moves.forgetResult()
    }

    /** The user is sure that the hub of a lost move will never run again. */
    public fun confirmHubIsOff() {
        moves.confirmHubIsOff()
    }
}
