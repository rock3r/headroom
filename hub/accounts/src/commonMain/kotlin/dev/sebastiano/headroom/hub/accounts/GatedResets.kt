package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAvailability
import dev.sebastiano.headroom.model.ResetProvider

/**
 * The resets of the app's [own] accounts. It uses none while the gate is closed, and none of a
 * provider whose resets a hub that nobody can ask may be using.
 */
public class GatedResets(private val own: ResetProvider, private val moves: MoveKeeper) :
    ResetProvider by own {
    override fun forSheet(account: Account, shown: ResetAvailability): ResetProvider =
        GatedResets(own.forSheet(account, shown), moves)

    override suspend fun redeem(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome {
        if (moves.isHeld(account.provider)) return RedeemOutcome.Cooldown
        return moves.gate.pass({ RedeemOutcome.Cooldown }) {
            own.redeem(account, poolId, attemptKey)
        }
    }

    override suspend fun check(
        account: Account,
        poolId: String,
        attemptKey: ResetAttemptKey,
    ): RedeemOutcome =
        moves.gate.pass({ RedeemOutcome.Unconfirmed }) { own.check(account, poolId, attemptKey) }

    override suspend fun askForMore(account: Account): AskOutcome {
        if (moves.isHeld(account.provider)) return AskOutcome.Throttled
        return moves.gate.pass({ AskOutcome.Throttled }) { own.askForMore(account) }
    }
}
