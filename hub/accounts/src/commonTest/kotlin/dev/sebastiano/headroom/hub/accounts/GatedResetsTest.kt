package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetProvider
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.test.runTest

class GatedResetsTest {
    private val account = Account("a", Provider.Codex, "me@example.com")
    private val key = ResetAttemptKey("key")
    private val shown = ResetAvailability(emptyList())
    private val own = Counting()

    private fun after(move: SavedMove?) =
        GatedResets(own, MoveKeeper(ForgetfulMoveStore().apply { save(move) }))

    @Test
    fun `without a move the resets are the app's`() = runTest {
        use(after(null))
        assertEquals(listOf("redeem", "check", "ask"), own.calls)
    }

    @Test
    fun `nothing is used while the accounts are on their way`() = runTest {
        val resets = after(SavedMove(MovePhase.CommitPending, "id", "hub"))
        assertEquals(RedeemOutcome.Cooldown, resets.redeem(account, "pool", key))
        assertEquals(RedeemOutcome.Unconfirmed, resets.check(account, "pool", key))
        assertEquals(AskOutcome.Throttled, resets.askForMore(account))
        use(resets.forSheet(account, shown))
        assertEquals(emptyList(), own.calls)
    }

    @Test
    fun `a lost move holds back the resets of its providers only`() = runTest {
        val lost = LostMove("id", "hub", setOf(Provider.Codex.id))
        val resets = after(SavedMove(MovePhase.Over, lost = listOf(lost)))
        assertEquals(RedeemOutcome.Cooldown, resets.redeem(account, "pool", key))
        assertEquals(AskOutcome.Throttled, resets.askForMore(account))
        // What an earlier attempt of this app did can still be found out.
        resets.check(account, "pool", key)
        assertEquals(listOf("check"), own.calls)
        resets.redeem(Account("b", Provider.Claude, "me@example.com"), "pool", key)
        assertEquals(listOf("check", "redeem"), own.calls)
    }

    private suspend fun use(resets: ResetProvider) {
        resets.redeem(account, "pool", key)
        resets.check(account, "pool", key)
        resets.askForMore(account)
    }
}

private class Counting : ResetProvider {
    val calls = mutableListOf<String>()

    override suspend fun availability(account: Account): ResetAvailability? = null

    override suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome {
        calls += "redeem"
        return RedeemOutcome.NothingToReset
    }

    override fun openAttempt(account: Account): ResetAttempt? = null

    override fun closeAttempt(account: Account, attemptKey: ResetAttemptKey) = Unit

    override suspend fun check(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome {
        calls += "check"
        return RedeemOutcome.Unconfirmed
    }

    override suspend fun askForMore(account: Account): AskOutcome {
        calls += "ask"
        return AskOutcome.Throttled
    }
}
