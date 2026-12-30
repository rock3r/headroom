package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.model.AccountState
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update

/** Lets the app's own calls to the providers through, or stops them all. */
public class ProviderGate(isClosed: Boolean = false) {
    private data class State(val isClosed: Boolean, val running: Int = 0)

    private val state = MutableStateFlow(State(isClosed))

    /** Runs [work], or gives [otherwise] when the gate is closed. */
    public suspend fun <T> pass(otherwise: () -> T, work: suspend () -> T): T {
        if (!enter()) return otherwise()
        try {
            return work()
        } finally {
            state.update { it.copy(running = it.running - 1) }
        }
    }

    /** Lets nothing new through. What runs already goes on: see [waitUntilQuiet]. */
    internal fun close() {
        state.update { it.copy(isClosed = true) }
    }

    /** Returns when all that was running is over. */
    internal suspend fun waitUntilQuiet() {
        state.first { it.running == 0 }
    }

    internal fun open() {
        state.update { it.copy(isClosed = false) }
    }

    private fun enter(): Boolean {
        while (true) {
            val now = state.value
            if (now.isClosed) return false
            if (state.compareAndSet(now, now.copy(running = now.running + 1))) return true
        }
    }
}

/** The app's [own] accounts. It does not sync them while the gate is closed. */
public class GatedAccounts(
    private val own: AccountsRepository,
    private val moves: MoveKeeper,
) : AccountsRepository by own {
    /** Without those that are about to be removed. */
    override suspend fun current(): List<AccountState> =
        own.current().without(moves.current.value?.removing.orEmpty())

    override suspend fun refresh(accountId: String?) {
        moves.gate.pass({}) { own.refresh(accountId) }
    }
}

public fun List<AccountState>.without(accountIds: List<String>): List<AccountState> =
    if (accountIds.isEmpty()) this else filterNot { it.account.id in accountIds }
