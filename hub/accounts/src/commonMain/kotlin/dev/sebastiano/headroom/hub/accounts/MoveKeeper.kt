package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.model.Provider
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/**
 * Where a move to a hub is, here and on the disk. Its [gate] is closed from the first moment when
 * the app may not use its own sign-ins, so make it before anything that can contact a provider.
 */
public class MoveKeeper(private val store: MoveStore = ForgetfulMoveStore()) {
    private val mutableCurrent = MutableStateFlow(store.load())
    public val current: StateFlow<SavedMove?> = mutableCurrent.asStateFlow()

    public val gate: ProviderGate = ProviderGate(isClosed = current.value.closesGate)

    /** Whether a hub that nobody can ask may be using the resets of this [provider]. */
    public fun isHeld(provider: Provider): Boolean =
        current.value?.lost.orEmpty().any { provider.id in it.providers }

    /** @return false when the disk did not take it. Then nothing has changed. */
    internal fun change(edit: (SavedMove?) -> SavedMove?): Boolean {
        val new = edit(current.value)
        if (new != current.value && !store.save(new)) return false
        mutableCurrent.value = new
        if (new.closesGate) gate.close() else gate.open()
        return true
    }

    /** Tries until it is saved. */
    internal suspend fun changeForSure(edit: (SavedMove) -> SavedMove?) {
        while (!change { it?.let(edit) }) delay(PAUSE)
    }

    /** The move is over. Only the lost ones stay. */
    internal suspend fun end() {
        changeForSure { move ->
            if (move.lost.isEmpty()) null else SavedMove(MovePhase.Over, lost = move.lost)
        }
    }

    private companion object {
        val PAUSE = 5.seconds
    }
}
