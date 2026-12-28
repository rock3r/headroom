package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.client.HubAnswer
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.client.HubMoveAnswer
import dev.sebastiano.headroom.hub.client.HubMoveRequest
import dev.sebastiano.headroom.hub.protocol.MoveAnswer
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MoveState

/** What went wrong with a move. */
public enum class HubMoveProblem {
    /** This app could not save where the move is. */
    CouldNotSave,
    /** An account came or went after the user chose. */
    Changed,
    /** This app could not read all of an account, for example because the Keychain is locked. */
    CouldNotRead,
    /** The hub did not answer. */
    Unreachable,
    /** Not all of it arrived. */
    Incomplete,
    /** The hub uses a reset of one of the accounts right now. */
    Busy,
    /** Two of the accounts are the same subscription. */
    SameTwice,
    /** An attempt to use a reset is still open, and needs a ZCode sign-in that the hub has not. */
    OtherLink,
    /** The hub does not know this kind of account. */
    NotForThisHub,
    /** The hub waited too long, and has deleted what it got. */
    TooLate,
    /** The hub answers, but it does not say what became of the move. */
    LostTrack,
    /** The accounts are on the hub, but this app could not remove its own sign-ins. */
    CouldNotRemove,
}

/** @property accountId in the app, if it is about one account. */
internal data class MoveTrouble(val problem: HubMoveProblem, val accountId: String? = null)

/** What the hub says about a commit, or about the end of a move. */
internal sealed interface MoveEnd {
    data class Committed(val receipts: List<MoveReceipt>) : MoveEnd

    /** The hub will never use the accounts. */
    data object Aborted : MoveEnd

    /** The hub has changed nothing. */
    data class Refused(val trouble: MoveTrouble) : MoveEnd

    /** The hub has no such move of this device. */
    data object NotThere : MoveEnd

    /** Nobody knows. The hub may have done it. */
    data class NoAnswer(val problem: HubMoveProblem) : MoveEnd
}

/** The steps of one move, with the hub that has the ID [hubId] and no other. */
internal class MoveCalls(private val live: HubLive, private val hubId: String) {
    /** @return what went wrong, or null when the hub has all of the [content]. */
    suspend fun prepare(id: String, content: MoveRequest): MoveTrouble? {
        val said = (ask(HubMoveRequest.Prepare(id, content)) as? HubAnswer.Ok)?.value
        return when (said) {
            is HubMoveAnswer.Is ->
                when {
                    said.answer.state != MoveState.Prepared -> MoveTrouble(HubMoveProblem.TooLate)
                    !said.answer.receipts.areFor(content) -> MoveTrouble(HubMoveProblem.Incomplete)
                    else -> null
                }
            is HubMoveAnswer.Refused -> said.refusal.toTrouble()
            HubMoveAnswer.NotThere -> MoveTrouble(HubMoveProblem.NotForThisHub)
            null -> MoveTrouble(HubMoveProblem.Unreachable)
        }
    }

    suspend fun commit(id: String): MoveEnd = end(HubMoveRequest.Commit(id))

    suspend fun abort(id: String): MoveEnd = end(HubMoveRequest.Abort(id))

    private suspend fun end(request: HubMoveRequest): MoveEnd =
        when (val answer = ask(request)) {
            is HubAnswer.Ok ->
                when (val said = answer.value) {
                    is HubMoveAnswer.Is -> said.answer.toEnd()
                    is HubMoveAnswer.Refused -> MoveEnd.Refused(said.refusal.toTrouble())
                    HubMoveAnswer.NotThere -> MoveEnd.NotThere
                }
            HubAnswer.UnknownDevice -> MoveEnd.NoAnswer(HubMoveProblem.LostTrack)
            else -> MoveEnd.NoAnswer(HubMoveProblem.Unreachable)
        }

    private suspend fun ask(request: HubMoveRequest): HubAnswer<HubMoveAnswer>? =
        if (live.pairedHubId == hubId) live.move(request) else null
}

private fun MoveAnswer.toEnd(): MoveEnd =
    when (state) {
        MoveState.Committed -> MoveEnd.Committed(receipts)
        MoveState.Aborted -> MoveEnd.Aborted
        MoveState.Prepared,
        MoveState.Unknown -> MoveEnd.NoAnswer(HubMoveProblem.LostTrack)
    }

private fun MoveRefusal.toTrouble() =
    MoveTrouble(
        when (problem) {
            MoveProblem.Busy -> HubMoveProblem.Busy
            MoveProblem.SameTwice -> HubMoveProblem.SameTwice
            MoveProblem.OtherLink -> HubMoveProblem.OtherLink
            MoveProblem.OtherContent,
            MoveProblem.Unreadable,
            MoveProblem.Unknown -> HubMoveProblem.NotForThisHub
        },
        accountId,
    )
