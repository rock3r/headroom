package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.CursorCredential
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.ZCodeCredential
import dev.sebastiano.headroom.data.StoredHistory
import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.hub.protocol.LiveWindowKind
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MovedAccount
import dev.sebastiano.headroom.hub.protocol.MovedAttempt
import dev.sebastiano.headroom.hub.protocol.MovedEvent
import dev.sebastiano.headroom.hub.protocol.MovedPoint
import dev.sebastiano.headroom.hub.protocol.MovedSignIn
import dev.sebastiano.headroom.hub.protocol.SignInRequest
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttemptKey
import dev.sebastiano.headroom.model.ResetAttemptState
import dev.sebastiano.headroom.model.ResetEventKind
import dev.sebastiano.headroom.model.ResetUseSource
import dev.sebastiano.headroom.model.canRedeemResets
import dev.sebastiano.headroom.model.isSameExpiryAs
import kotlin.time.Instant
import kotlinx.io.IOException

/**
 * All that the app has saved about its accounts. Each function throws an [IOException] for what is
 * there and cannot be read: a move must be complete, or not happen.
 */
public interface AccountRecords {
    /** @param id of an account, or of its second sign-in. Null when there is none. */
    public suspend fun signIn(id: String): StoredCredential?

    /**
     * The same as [signIn], but also null when it cannot be read now. Use it for all that the user
     * did not ask for, because [signIn] can make the system ask for a password.
     */
    public suspend fun signInQuietly(id: String): StoredCredential?

    public suspend fun history(accountId: String): StoredHistory

    public suspend fun attempts(accountId: String): List<ResetAttempt>
}

/** For an app that cannot give its accounts away. */
public object NoRecords : AccountRecords {
    override suspend fun signIn(id: String): StoredCredential? = null

    override suspend fun signInQuietly(id: String): StoredCredential? = null

    override suspend fun history(accountId: String): StoredHistory =
        StoredHistory(emptyList(), emptyList())

    override suspend fun attempts(accountId: String): List<ResetAttempt> = emptyList()
}

/** @property accountId the one that cannot move. */
internal class CannotExport(val accountId: String, cause: Throwable? = null) :
    Exception("Could not read all of account $accountId", cause)

/** Collects what a hub needs to go on with the accounts. */
internal class MoveExport(private val records: AccountRecords, private val clock: () -> Instant) {
    /**
     * @param handled the keys of the resets that automatic use has dealt with, for good or bad.
     * @throws CannotExport when something cannot be read.
     */
    suspend fun of(accounts: List<Account>, handled: List<String>): MoveRequest =
        MoveRequest(accounts.map { of(it, handled) })

    private suspend fun of(account: Account, handled: List<String>): MovedAccount =
        try {
            val signIn = records.signIn(account.id) ?: throw CannotExport(account.id)
            val history = records.history(account.id)
            val attempts = records.attempts(account.id)
            MovedAccount(
                id = account.id,
                provider = account.provider.id,
                label = account.label,
                signIn = signIn.toMoved(),
                links = linksOf(account),
                nickname = account.nickname,
                points =
                    history.points.map {
                        MovedPoint(it.windowId, it.atEpochMs, it.usedPercent, it.resetsAtEpochMs)
                    },
                events = history.events.map { it.toMoved(account) },
                attempts = attempts.map { it.toMoved() } + handled(account, handled, attempts),
                // An older version may have forgotten an attempt, and nobody can tell.
                needsCheck = account.provider.canRedeemResets(),
            )
        } catch (failure: IOException) {
            throw CannotExport(account.id, failure)
        }

    private suspend fun linksOf(account: Account): Map<String, MovedSignIn> {
        val (name, id) =
            when (account.provider) {
                Provider.ZAi -> SignInRequest.ZCODE to ZCodeCredential.idFor(account.id)
                Provider.Grok -> SignInRequest.CURSOR to CursorCredential.idFor(account.id)
                else -> return emptyMap()
            }
        return records.signIn(id)?.let { mapOf(name to it.toMoved()) }.orEmpty()
    }

    /** As closed attempts, so that the hub does not use these resets by itself either. */
    private fun handled(
        account: Account,
        keys: List<String>,
        attempts: List<ResetAttempt>,
    ): List<MovedAttempt> = keys.mapNotNull { key ->
        val expiresAt =
            key.substringAfterLast('/').toLongOrNull()?.let(Instant::fromEpochMilliseconds)
        val start = "${account.id}/"
        if (!key.startsWith(start) || expiresAt == null || expiresAt <= clock()) {
            return@mapNotNull null
        }
        val poolId = key.removePrefix(start).substringBeforeLast('/')
        val isKnown = attempts.any {
            it.poolId == poolId &&
                it.isAutomatic &&
                it.target?.expiresAt?.isSameExpiryAs(expiresAt) == true
        }
        if (isKnown) null
        else
            MovedAttempt(
                key = ResetAttemptKey.mint().value,
                poolId = poolId,
                at = clock().toEpochMilliseconds(),
                state = MovedAttempt.CLOSED,
                expiresAt = expiresAt.toEpochMilliseconds(),
                isAutomatic = true,
            )
    }
}

/** Whether all of the [request] has arrived. */
internal fun List<MoveReceipt>.areFor(request: MoveRequest): Boolean =
    map { it.arrived() }.toSet() == request.accounts.map { it.sent() }.toSet() &&
        size == request.accounts.size

private fun MoveReceipt.arrived() = MoveReceipt(id, links, points, events, attempts)

private fun MovedAccount.sent() =
    MoveReceipt(id, links.keys, points.size, events.size, attempts.size)

private fun StoredCredential.toMoved() =
    MovedSignIn(
        kind =
            when (kind) {
                CredentialKind.OAuth -> MovedSignIn.OAUTH
                CredentialKind.ApiKey -> MovedSignIn.API_KEY
            },
        accessToken = accessToken,
        refreshToken = refreshToken,
        expiresAt = expiresAt?.toEpochMilliseconds(),
        providerAccountId = providerAccountId,
        label = label,
        extras = extras,
    )

private fun ResetAttempt.toMoved() =
    MovedAttempt(
        key = key,
        poolId = poolId,
        at = at.toEpochMilliseconds(),
        state =
            when (state) {
                ResetAttemptState.Open -> MovedAttempt.OPEN
                ResetAttemptState.Used -> MovedAttempt.USED
                ResetAttemptState.Closed -> MovedAttempt.CLOSED
            },
        targetId = target?.id,
        expiresAt = target?.expiresAt?.toEpochMilliseconds(),
        availableBefore = target?.availableBefore,
        isAutomatic = isAutomatic,
    )

private fun ResetEventEntity.toMoved(account: Account) =
    MovedEvent(
        poolId = poolId,
        poolLabel = poolLabel,
        kind =
            when (kind) {
                ResetEventKind.Used.name -> MovedEvent.USED
                ResetEventKind.Expired.name -> MovedEvent.EXPIRED
                else -> throw CannotExport(account.id)
            },
        at = atEpochMs,
        expiresAt = expiresAtEpochMs,
        isFromHeadroom = source == ResetUseSource.Headroom.name,
        givenBack =
            listOf(
                    LiveWindowKind.Session to givenBackSession,
                    LiveWindowKind.Daily to givenBackDaily,
                    LiveWindowKind.Weekly to givenBackWeekly,
                    LiveWindowKind.Monthly to givenBackMonthly,
                )
                .mapNotNull { (kind, percent) -> percent?.let { kind to it } }
                .toMap(),
        isEstimated = givenBackEstimated,
        attemptKey = attemptKey,
        isSettled = settled,
    )
