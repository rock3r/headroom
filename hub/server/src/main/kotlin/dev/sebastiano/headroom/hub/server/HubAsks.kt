package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.data.account.ResetCredentials
import dev.sebastiano.headroom.hub.protocol.LiveAsk
import dev.sebastiano.headroom.hub.protocol.LiveAskAnswer
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AskOutcome
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.RedeemOutcome
import dev.sebastiano.headroom.quota.ResetAsker
import dev.sebastiano.headroom.quota.ResetClients
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What became of a request for another reset. */
internal sealed interface AskReply {
    data class Answer(val ask: LiveAsk) : AskReply

    /** Another device asks for the same account now. */
    data object Busy : AskReply

    /** There is no such account. */
    data object Unknown : AskReply
}

/**
 * Asks a provider for another reset, only when the user wants it. A provider allows this only from
 * time to time, so the hub saves when the next request may go out. It also saves the key before the
 * request goes out, so that a repeated request does not count as a second one.
 *
 * @param requests gets some time to end when the hub stops.
 */
internal class HubAsks(
    private val dao: ResetAskDao,
    private val clients: ResetClients,
    private val accounts: ResetAccounts,
    private val clock: Clock,
    private val requests: CoroutineScope,
) {
    private class Running(val key: String, val job: Deferred<LiveAsk>)

    private val gate = Mutex()
    private val running = mutableMapOf<String, Running>()

    suspend fun ask(accountId: String, key: String): AskReply {
        val job = gate.withLock {
            running[accountId]?.let {
                return@withLock if (it.key == key) it.job else return AskReply.Busy
            }
            val found =
                accounts.list().find { it.state.account.id == accountId } ?: return AskReply.Unknown
            val account = found.state.account
            val asker = clients.asker(account.provider)
            if (asker == null || !found.canUseResets) {
                return AskReply.Answer(LiveAsk(LiveAskAnswer.Unsupported))
            }
            val last = dao.of(accountId)
            last?.replyTo(key)?.let {
                return AskReply.Answer(it)
            }
            val sentKey = last?.takeIf { it.isOpen }?.sentKey ?: key
            run(ResetAskEntity(accountId, askKey = key, sentKey = sentKey), account, asker)
        }
        return AskReply.Answer(job.await())
    }

    /** What the hub can say without a new request to the provider. */
    private fun ResetAskEntity.replyTo(key: String): LiveAsk? {
        val said = answer
        val next = nextAt?.takeIf { it > clock.now().toEpochMilliseconds() }
        return when {
            askKey == key && said != null && !canSendAgain -> LiveAsk(said, nextAt)
            next != null -> LiveAsk(LiveAskAnswer.NotYet, next)
            else -> null
        }
    }

    /** The caller may go away, and the request goes on. */
    private fun run(ask: ResetAskEntity, account: Account, asker: ResetAsker): Deferred<LiveAsk> {
        val job =
            requests.async(start = CoroutineStart.LAZY) {
                try {
                    send(ask, account, asker)
                } finally {
                    withContext(NonCancellable) {
                        gate.withLock { running.remove(ask.accountId) }
                    }
                }
            }
        running[ask.accountId] = Running(ask.askKey, job)
        job.start()
        return job
    }

    private suspend fun send(
        ask: ResetAskEntity,
        account: Account,
        asker: ResetAsker,
    ): LiveAsk {
        val credentials =
            when (val found = accounts.credentials(account)) {
                is ResetCredentials.Ready -> found.value
                is ResetCredentials.Missing -> return LiveAsk(found.outcome.whyNotAsked)
            }
        dao.save(ask)
        val answer = asker.askOnce(credentials, ask.sentKey)
        val done =
            ask.copy(
                answer = answer.outcome.liveAnswer,
                canSendAgain = answer.canSendAgain,
                nextAt = answer.nextAt?.toEpochMilliseconds(),
            )
        dao.save(done)
        // The device can use the new reset only with the numbers that show it.
        if (answer.outcome is AskOutcome.Granted) accounts.refresh(account.id)
        return LiveAsk(answer.outcome.liveAnswer, done.nextAt)
    }
}

private val AskOutcome.liveAnswer: LiveAskAnswer
    get() =
        when (this) {
            is AskOutcome.Granted -> LiveAskAnswer.Granted
            is AskOutcome.NotYet -> LiveAskAnswer.NotYet
            AskOutcome.Throttled -> LiveAskAnswer.Throttled
            is AskOutcome.Failed -> kind.askFailure
            AskOutcome.Unsupported -> LiveAskAnswer.Unsupported
        }

private val RedeemOutcome.whyNotAsked: LiveAskAnswer
    get() = if (this is RedeemOutcome.Failed) kind.askFailure else LiveAskAnswer.SignInAgain

private val QuotaErrorKind.askFailure: LiveAskAnswer
    get() =
        when (this) {
            QuotaErrorKind.Auth -> LiveAskAnswer.SignInAgain
            QuotaErrorKind.Network -> LiveAskAnswer.Network
            else -> LiveAskAnswer.Unknown
        }
