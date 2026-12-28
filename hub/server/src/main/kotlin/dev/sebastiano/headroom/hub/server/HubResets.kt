package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.hub.protocol.LiveAttemptAction
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.ResetRefusalReason
import dev.sebastiano.headroom.hub.protocol.UseReset
import dev.sebastiano.headroom.model.ResetEventLog
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.quota.ResetClients
import java.util.UUID
import kotlin.time.Clock
import kotlin.time.Duration.Companion.hours
import kotlin.time.Duration.Companion.minutes
import kotlin.time.Instant
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.shareIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext

/** What became of a request to use a reset, or to settle an attempt. */
internal sealed interface ResetReply {
    data class Attempt(val attempt: ResetAttemptEntity) : ResetReply

    /** Nothing has started, and nothing is saved. */
    data class Refused(val reason: ResetRefusalReason) : ResetReply

    /** There is no such account or attempt. */
    data object Unknown : ResetReply
}

/**
 * Uses the resets of the hub's accounts. The hub is the only one that does this for all devices, so
 * these rules hold for all of them:
 * - An account has one attempt at a time.
 * - The reset is chosen and saved before the request goes out.
 * - An attempt that may have used its reset stops all others until it is clear, or until the user
 *   gives up on it.
 *
 * @param work ends when the hub stops.
 * @param requests gets some time to end after that, because a request that uses a reset cannot be
 *   taken back.
 */
internal class HubResets(
    private val dao: ResetAttemptDao,
    events: ResetEventLog,
    clients: ResetClients,
    private val accounts: ResetAccounts,
    private val clock: Clock,
    private val work: CoroutineScope,
    private val requests: CoroutineScope,
) {
    private class Running(
        val key: String,
        val request: UseReset?,
        val job: Deferred<ResetAttemptEntity>,
    )

    private val book = TicketBook()
    private val gate = Mutex()
    private val sender = ResetSender(dao, events, clients, accounts, clock, work, book::end)
    private val running = MutableStateFlow<Map<String, Running>>(emptyMap())

    /** All accounts with their tickets and attempts, now and after each change. */
    val all: Flow<List<HubAccount>> =
        combine(accounts.all, dao.observe(), running, minutes(), ::withResets)
            .distinctUntilChanged()
            .shareIn(work, SharingStarted.Lazily, replay = 1)

    /** Call this before anybody can ask for a reset. The last run may have ended in a request. */
    suspend fun recover() = dao.interrupted()

    fun start() {
        work.launch { combine(accounts.all, minutes()) { all, _ -> all }.collect(::tidy) }
    }

    /**
     * Runs [block] while no attempt can start. It gets the accounts whose attempt has started
     * already, and has not ended.
     */
    suspend fun <T> withoutNewAttempts(block: suspend (busy: Set<String>) -> T): T = gate.withLock {
        block(running.value.keys)
    }

    /** Uses one reset, or gives the attempt that already has this [key]. */
    suspend fun use(accountId: String, key: String, request: UseReset): ResetReply {
        val job = gate.withLock {
            val current = running.value[accountId]
            if (current != null) {
                val isSame = current.key == key && current.request == request
                if (!isSame) return ResetReply.Refused(ResetRefusalReason.Busy)
                return@withLock current.job
            }
            dao.byKey(key)?.let {
                return it.answerTo(accountId, request)
            }
            val account =
                accounts.list().find { it.state.account.id == accountId }
                    ?: return ResetReply.Unknown
            val attempts = dao.ofAccount(accountId)
            if (attempts.any { it.isOpen }) return ResetReply.Refused(ResetRefusalReason.Busy)
            val pool =
                account.poolFor(request, attempts)
                    ?: return ResetReply.Refused(ResetRefusalReason.OldTicket)
            run(accountId, key, request) {
                sender.redeem(account.state.account, pool, key, request.ticket)
            }
        }
        return ResetReply.Attempt(job.await())
    }

    /**
     * Uses the next reset of [pool] without a person. Returns null when the account has another
     * attempt, or when it is not certain that the last used reset is gone from its list.
     *
     * @param mayStart looks a last time, when nothing else can change the attempts any more.
     */
    suspend fun useByItself(
        accountId: String,
        pool: ResetPool,
        limit: SendLimit,
        mayStart: suspend (HubAccount) -> Boolean,
    ): ResetAttemptEntity? {
        val key = UUID.randomUUID().toString()
        val job = gate.withLock {
            if (running.value[accountId] != null) return null
            val account = accounts.list().find { it.state.account.id == accountId } ?: return null
            val permit = account.permitFor(pool, dao.ofAccount(accountId), clock.now())
            if (permit != ResetPermit.Yes(usedAt = null) || !mayStart(account)) return null
            run(accountId, key, null) {
                sender.redeem(account.state.account, pool, key, NO_TICKET, limit)
            }
        }
        return job.await()
    }

    private fun HubAccount.poolFor(
        request: UseReset,
        attempts: List<ResetAttemptEntity>,
    ): ResetPool? {
        val pool = state.snapshot?.resets?.pools?.find { it.id == request.poolId } ?: return null
        val ticket = ticketFor(pool, attempts)
        return pool.takeIf { ticket != null && ticket.id == request.ticket }
    }

    private fun HubAccount.ticketFor(
        pool: ResetPool,
        attempts: List<ResetAttemptEntity>,
    ): PoolTicket? =
        when (val permit = permitFor(pool, attempts, clock.now())) {
            ResetPermit.No -> null
            is ResetPermit.Yes -> book.ticket(state.account.id, pool, permit.usedAt)
        }

    /**
     * Does what the user chose for an attempt that is not clear: see [LiveAttemptAction].
     *
     * @param limit only for a request that the hub sends by itself.
     */
    suspend fun settle(
        accountId: String,
        key: String,
        action: String,
        limit: SendLimit? = null,
    ): ResetReply {
        val job = gate.withLock {
            if (running.value[accountId] != null) {
                return ResetReply.Refused(ResetRefusalReason.Busy)
            }
            val attempt =
                dao.byKey(key)?.takeIf { it.accountId == accountId } ?: return ResetReply.Unknown
            // Another device was faster.
            if (attempt.state != LiveAttemptState.Unconfirmed) return ResetReply.Attempt(attempt)
            val found =
                accounts.list().find { it.state.account.id == accountId }
                    ?: return ResetReply.Unknown
            val account = found.state.account
            // A move may have brought this attempt a moment ago.
            val needsUser = limit != null && found.needsCheck
            val target = attempt.target
            when {
                needsUser || action !in attempt.actions ->
                    return ResetReply.Refused(ResetRefusalReason.NotPossible)
                // Without a target, there is nothing else to do.
                target == null || action == LiveAttemptAction.CLOSE -> {
                    val closed = attempt.changed(LiveAttemptState.Closed, clock.now())
                    dao.save(closed)
                    return ResetReply.Attempt(closed)
                }
                action == LiveAttemptAction.RETRY ->
                    run(accountId, key, null) { sender.sendAgain(account, attempt, target, limit) }
                else -> run(accountId, key, null) { sender.check(account, attempt, target) }
            }
        }
        return ResetReply.Attempt(job.await())
    }

    /** The caller may go away, and the attempt goes on. */
    private fun run(
        accountId: String,
        key: String,
        request: UseReset?,
        attempt: suspend () -> ResetAttemptEntity,
    ): Deferred<ResetAttemptEntity> {
        val job =
            requests.async(start = CoroutineStart.LAZY) {
                try {
                    attempt()
                } finally {
                    withContext(NonCancellable) {
                        dao.interrupted(key)
                        running.update { it - accountId }
                    }
                }
            }
        running.update { it + (accountId to Running(key, request, job)) }
        job.start()
        return job
    }

    private fun withResets(
        all: List<HubAccount>,
        attempts: List<ResetAttemptEntity>,
        running: Map<String, Running>,
        now: Instant,
    ): List<HubAccount> = all.map { account ->
        val id = account.state.account.id
        val mine = attempts.filter { it.accountId == id }
        val pools = account.state.snapshot?.resets?.pools.orEmpty()
        val tickets =
            if (id in running) emptyMap()
            else
                pools
                    .mapNotNull { pool -> account.ticketFor(pool, mine)?.let { pool.id to it } }
                    .toMap()
        val shown = mine.filter {
            it.isOpen || now - Instant.fromEpochMilliseconds(it.changedAt) < SHOWN_FOR
        }
        account.copy(resets = AccountResets(tickets, shown))
    }

    /** Ends what a new sync, or the time, has made clear. */
    private suspend fun tidy(all: List<HubAccount>) {
        val now = clock.now()
        all.forEach { account ->
            val snapshot = account.state.snapshot
            dao.ofAccount(account.state.account.id).forEach { attempt ->
                val expiry = attempt.expiry
                val isUsed = attempt.state == LiveAttemptState.Used && !attempt.isGone
                val isOver =
                    attempt.state == LiveAttemptState.Unconfirmed &&
                        expiry != null &&
                        snapshot != null &&
                        snapshot.fetchedAt > expiry &&
                        !snapshot.resetsReadFailed
                if (isUsed && attempt.isGoneFrom(snapshot)) dao.setGone(attempt.attemptKey)
                if (isOver) dao.setExpired(attempt.attemptKey, now.toEpochMilliseconds())
            }
        }
    }

    /** Some rules depend on the time, so nothing may wait for a change of the accounts. */
    private fun minutes(): Flow<Instant> = flow {
        while (true) {
            emit(clock.now())
            delay(1.minutes)
        }
    }

    private companion object {
        /** A device that was away for a short time still sees how an attempt ended. */
        val SHOWN_FOR = 24.hours

        /** The hub decides by itself, and no device can send the same request. */
        const val NO_TICKET = ""
    }
}

private fun ResetAttemptEntity.answerTo(accountId: String, request: UseReset): ResetReply {
    val isSame = this.accountId == accountId && poolId == request.poolId && ticket == request.ticket
    return if (isSame) ResetReply.Attempt(this)
    else ResetReply.Refused(ResetRefusalReason.OtherRequest)
}

/** This attempt with a new [state], from [now] on. */
internal fun ResetAttemptEntity.changed(state: LiveAttemptState, now: Instant) =
    copy(state = state, changedAt = now.toEpochMilliseconds())
