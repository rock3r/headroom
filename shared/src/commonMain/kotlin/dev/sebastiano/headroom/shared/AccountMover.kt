package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.hub.client.HubLive
import dev.sebastiano.headroom.hub.protocol.LiveCapability
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import kotlin.time.Duration
import kotlin.time.Duration.Companion.seconds
import kotlin.uuid.Uuid
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** What the mover needs of the app. @property accounts all of them, also those being removed. */
internal class MoverParts(
    val accounts: AccountsRepository,
    val export: MoveExport,
    val leaving: LeavingAccounts,
    val compute: CoroutineDispatcher,
)

/** What became of one account of the last move. */
internal class Moved(val account: MovingAccount, val receipt: MoveReceipt)

/**
 * Gives the app's accounts to the hub. At each moment only one side may use a sign-in, also when
 * the app, the hub or the network stops halfway:
 * - Until the app asks for the commit, the accounts are the app's, and the user can cancel.
 * - From then on only the hub can say whose they are. The app does not use them until it says so.
 * - Once they are the hub's, the app deletes its own sign-ins, and tries again until they are gone.
 *
 * Each step is saved before it starts. Call it from the thread of the [scope].
 */
internal class AccountMover(
    private val keeper: MoveKeeper,
    private val parts: MoverParts,
    private val live: HubLive,
    private val scope: CoroutineScope,
) {
    val trouble = MutableStateFlow<MoveTrouble?>(null)
    val moved = MutableStateFlow(emptyList<Moved>())
    private var job: Job? = null

    val canMove: Boolean
        get() = LiveCapability.MOVE_ACCOUNTS in live.view.value?.state?.can.orEmpty()

    init {
        goOn()
        scope.launch {
            combine(live.view, keeper.current) { view, move ->
                    if (view?.isLive == true) move?.lost.orEmpty() else emptyList()
                }
                .distinctUntilChanged()
                .collectLatest(::findLost)
        }
    }

    /**
     * @param accountIds those that go to the hub. All others are removed after it.
     * @param handled see [MoveExport.of].
     */
    fun start(accountIds: Set<String>, handled: List<String>) {
        val hubId = live.pairedHubId
        if (hubId == null || !canMove || keeper.current.value.closesGate) return
        run {
            val all = parts.accounts.current()
            val (going, others) = all.partition { it.account.id in accountIds }
            if (going.isEmpty()) return@run
            val move =
                SavedMove(
                    MovePhase.Preparing,
                    Uuid.random().toString(),
                    hubId,
                    going.map {
                        MovingAccount(it.account.id, it.account.provider.id, it.displayName(all))
                    },
                    others.map { it.account.id },
                )
            if (!keeper.change { move.copy(lost = it?.lost.orEmpty()) }) {
                trouble.value = MoveTrouble(HubMoveProblem.CouldNotSave)
                return@run
            }
            keeper.gate.waitUntilQuiet()
            // A sign-in that was running has ended now. The user has not decided about its account.
            val ids = parts.accounts.current().map { it.account.id }.toSet()
            val problem =
                if (ids == all.map { it.account.id }.toSet()) prepare(move, handled)
                else MoveTrouble(HubMoveProblem.Changed)
            if (problem == null) commit(move) else giveBack(problem)
        }
    }

    /** The accounts stay in the app. It does nothing once the app has asked for the commit. */
    fun cancel() {
        if (keeper.current.value?.phase == MovePhase.Preparing) run { giveBack(null) }
    }

    /** Does the open step again now. */
    fun tryAgain() {
        val phase = keeper.current.value?.phase
        if (phase == MovePhase.CommitPending || phase == MovePhase.Cleanup) goOn()
    }

    /**
     * The user does not want to wait for the hub's answer. The hub may have the accounts, so the
     * app can never use these sign-ins again: it deletes them.
     */
    fun giveUp() {
        if (keeper.current.value?.phase != MovePhase.CommitPending) return
        run {
            val unknown =
                parts.accounts.current().map {
                    MovingAccount(it.account.id, it.account.provider.id, it.account.name)
                }
            keeper.changeForSure { move ->
                // The app may not know which accounts it was about. Then it can be any of them.
                val gone = move.moving.ifEmpty { unknown }
                val lost = LostMove(move.id, move.hubId, gone.map { it.provider }.toSet())
                move.copy(
                    phase = MovePhase.Cleanup,
                    others = emptyList(),
                    removing = gone.map { it.id },
                    lost = move.lost + lost,
                )
            }
            cleanUp()
        }
    }

    /** The user says that no hub uses the accounts of the lost moves any more. */
    fun forgetLost() {
        keeper.change { move ->
            move?.copy(lost = emptyList())?.takeIf { it.phase != MovePhase.Over }
        }
    }

    private fun run(work: suspend () -> Unit) {
        job?.cancel()
        trouble.value = null
        job = scope.launch { work() }
    }

    /** Continues where the app stopped. */
    private fun goOn() {
        val move = keeper.current.value ?: return
        when (move.phase) {
            // The hub may have some of it, but nobody has asked it to use anything.
            MovePhase.Preparing -> run { giveBack(null) }
            MovePhase.CommitPending -> run { settle(move) }
            MovePhase.Cancelled -> run { tellHub(move) }
            MovePhase.Cleanup -> run { cleanUp() }
            MovePhase.Over -> Unit
        }
    }

    private suspend fun prepare(move: SavedMove, handled: List<String>): MoveTrouble? {
        val ids = move.moving.map { it.id }
        val accounts = parts.accounts.current().map { it.account }.filter { it.id in ids }
        return try {
            val content = withContext(parts.compute) { parts.export.of(accounts, handled) }
            MoveCalls(live, move.hubId).prepare(move.id, content)
        } catch (failure: CannotExport) {
            MoveTrouble(HubMoveProblem.CouldNotRead, failure.accountId)
        }
    }

    private suspend fun commit(move: SavedMove) {
        if (keeper.change { it?.copy(phase = MovePhase.CommitPending) }) settle(move)
        else giveBack(MoveTrouble(HubMoveProblem.CouldNotSave))
    }

    private suspend fun giveBack(problem: MoveTrouble?) {
        trouble.value = problem
        keeper.changeForSure { it.copy(phase = MovePhase.Cancelled) }
        keeper.current.value?.let { tellHub(it) }
    }

    /** So that the hub deletes what it got. If it never hears of it, it does so after a day. */
    private suspend fun tellHub(move: SavedMove) {
        val pauses = pauses()
        while (live.pairedHubId == move.hubId) {
            val end = MoveCalls(live, move.hubId).abort(move.id)
            val isGone = end is MoveEnd.NoAnswer && end.problem == HubMoveProblem.LostTrack
            if (end !is MoveEnd.NoAnswer || isGone) break
            delay(pauses.next())
        }
        keeper.end()
    }

    /** Asks until the hub says whose the accounts are. */
    private suspend fun settle(move: SavedMove) {
        val calls = MoveCalls(live, move.hubId)
        val pauses = pauses()
        var busy = 0
        while (true) {
            val first = calls.commit(move.id)
            val isBusy = first is MoveEnd.Refused && first.trouble.problem == HubMoveProblem.Busy
            val end =
                when {
                    isBusy && busy++ < BUSY_TRIES -> first
                    // Whichever came first counts, so its answer is always the truth.
                    first is MoveEnd.Refused || first == MoveEnd.NotThere -> calls.abort(move.id)
                    else -> first
                }
            when (end) {
                is MoveEnd.Committed -> return finish(end.receipts)
                MoveEnd.Aborted -> {
                    val why = (first as? MoveEnd.Refused)?.trouble
                    keeper.end()
                    trouble.value = why ?: MoveTrouble(HubMoveProblem.TooLate)
                    return
                }
                is MoveEnd.Refused -> trouble.value = end.trouble
                MoveEnd.NotThere -> trouble.value = MoveTrouble(HubMoveProblem.LostTrack)
                is MoveEnd.NoAnswer -> trouble.value = MoveTrouble(end.problem)
            }
            delay(if (isBusy) BUSY_PAUSE else pauses.next())
        }
    }

    private suspend fun finish(receipts: List<MoveReceipt>) {
        trouble.value = null
        keeper.changeForSure { move ->
            move.copy(
                phase = MovePhase.Cleanup,
                newIds = receipts.mapNotNull { new -> new.hubId?.let { new.id to it } }.toMap(),
                removing = move.moving.map { it.id } + move.others,
            )
        }
        moved.value =
            keeper.current.value?.moving.orEmpty().mapNotNull { account ->
                receipts.find { it.id == account.id }?.let { Moved(account, it) }
            }
        cleanUp()
    }

    /** It asks for the Keychain only once, as macOS can ask the user each time. */
    private suspend fun cleanUp() {
        val move = keeper.current.value ?: return
        val left = parts.leaving.remove(move.removing, move.newIds)
        if (left.isEmpty()) keeper.end()
        else trouble.value = MoveTrouble(HubMoveProblem.CouldNotRemove, left.first())
    }

    /** The hub of a lost move is back. Its answer settles who has the accounts. */
    private suspend fun findLost(moves: List<LostMove>) {
        val pauses = pauses()
        // Another hub knows nothing about them.
        val open = moves.filter { it.hubId == live.pairedHubId }.toMutableList()
        while (open.isNotEmpty()) {
            for (move in open.toList()) {
                val end = MoveCalls(live, move.hubId).abort(move.id)
                if (end is MoveEnd.Committed || end == MoveEnd.Aborted) {
                    open -= move
                    keeper.changeForSure { saved -> saved.without(move) }
                }
            }
            if (open.isNotEmpty()) delay(pauses.next())
        }
    }

    private companion object {
        val BUSY_PAUSE = 5.seconds
        const val BUSY_TRIES = 6

        fun pauses(): Iterator<Duration> =
            generateSequence(5.seconds) { minOf(it * 2, 60.seconds) }.iterator()
    }
}

private fun SavedMove.without(move: LostMove): SavedMove? {
    val left = lost - move
    return copy(lost = left).takeIf { left.isNotEmpty() || phase != MovePhase.Over }
}
