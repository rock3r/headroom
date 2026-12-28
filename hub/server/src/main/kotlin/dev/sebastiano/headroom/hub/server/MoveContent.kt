package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.data.db.ResetEventEntity
import dev.sebastiano.headroom.data.db.UsagePointEntity
import dev.sebastiano.headroom.hub.protocol.LiveAttemptState
import dev.sebastiano.headroom.hub.protocol.LiveWindowKind
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveRefusal
import dev.sebastiano.headroom.hub.protocol.MoveRequest
import dev.sebastiano.headroom.hub.protocol.MovedAccount
import dev.sebastiano.headroom.hub.protocol.MovedAttempt
import dev.sebastiano.headroom.hub.protocol.MovedEvent
import dev.sebastiano.headroom.hub.protocol.MovedPoint
import dev.sebastiano.headroom.hub.protocol.MovedSignIn
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetEventKind
import dev.sebastiano.headroom.model.ResetUseSource
import kotlin.time.Instant

/** Ends a move, or a part of it, and undoes what the same transaction has written. */
internal class MoveRefused(val refusal: MoveRefusal) : Exception("The hub refuses this move")

/** A sign-in of a moved account. [identity] is null when nobody knows whose it is. */
internal class MovedTokens(val tokens: TokenSet, val identity: String?)

/** One account of a move that the hub can read to the end. */
internal class ReadableAccount(
    val moved: MovedAccount,
    val signIn: MovedTokens,
    val link: MovedLink?,
) {
    val provider: Provider
        get() = signIn.tokens.provider

    val hasOpenAttempt: Boolean
        get() = moved.attempts.any { it.state == MovedAttempt.OPEN }
}

internal class MovedLink(val service: LinkedService, val signIn: MovedTokens)

/** Reads the accounts of a move, or refuses it. Nothing is left out without a word. */
internal class MoveReader(private val identity: AccountIdentity) {
    fun read(request: MoveRequest): List<ReadableAccount> {
        val accounts = request.accounts.map { read(it) ?: it.refuse(MoveProblem.Unreadable) }
        val seen = mutableSetOf<String>()
        accounts.forEach { account ->
            val names = listOfNotNull("id ${account.moved.id}", account.signIn.identity)
            if (names.any { !seen.add(it) }) account.moved.refuse(MoveProblem.SameTwice)
        }
        return accounts
    }

    private fun read(account: MovedAccount): ReadableAccount? {
        val provider = Provider.fromId(account.provider) ?: return null
        val tokens = account.signIn.toTokens(provider) ?: return null
        val service = LinkedService.of(provider)
        val linked = service?.let { account.links[it.key] }
        val link = linked?.let {
            val found = it.toTokens(provider) ?: return null
            MovedLink(service, MovedTokens(found, identity.of(service, found)))
        }
        val hasAllLinks = account.links.size == listOfNotNull(link).size
        val isReadable =
            hasAllLinks &&
                account.attempts.all { it.hubState != null && KEY.matches(it.key) } &&
                account.events.all { it.hubKind != null }
        val signIn = MovedTokens(tokens, identity.of(tokens))
        return if (isReadable) ReadableAccount(account, signIn, link) else null
    }

    private fun MovedSignIn.toTokens(provider: Provider): TokenSet? {
        val kind =
            when (kind) {
                MovedSignIn.OAUTH -> CredentialKind.OAuth
                MovedSignIn.API_KEY -> CredentialKind.ApiKey
                else -> return null
            }
        return TokenSet(
            provider = provider,
            kind = kind,
            accessToken = accessToken,
            refreshToken = refreshToken,
            expiresAt = expiresAt?.let(Instant::fromEpochMilliseconds),
            providerAccountId = providerAccountId,
            label = label,
            extras = extras,
        )
    }

    private companion object {
        /** The hub sends the key to the provider. */
        val KEY = Regex("[0-9A-Za-z-]{16,64}")
    }
}

internal fun MovedAccount.refuse(problem: MoveProblem): Nothing =
    throw MoveRefused(MoveRefusal(problem, id))

/** Null when a later version of the app has added this state. */
private val MovedAttempt.hubState: LiveAttemptState?
    get() =
        when (state) {
            MovedAttempt.OPEN -> LiveAttemptState.Unconfirmed
            MovedAttempt.USED -> LiveAttemptState.Used
            MovedAttempt.CLOSED -> LiveAttemptState.Closed
            else -> null
        }

private val MovedEvent.hubKind: ResetEventKind?
    get() =
        when (kind) {
            MovedEvent.USED -> ResetEventKind.Used
            MovedEvent.EXPIRED -> ResetEventKind.Expired
            else -> null
        }

/** @param poolLabel what the provider calls the pool, if somebody knows it. */
internal fun MovedAttempt.toEntity(accountId: String, provider: Provider, poolLabel: String) =
    ResetAttemptEntity(
        attemptKey = key,
        accountId = accountId,
        provider = provider.id,
        poolId = poolId,
        poolLabel = poolLabel,
        ticket = "",
        at = at,
        changedAt = at,
        state = checkNotNull(hubState),
        targetId = targetId,
        expiresAt = expiresAt,
        availableBefore = availableBefore,
        isAutomatic = isAutomatic,
        wasOverBefore = state != MovedAttempt.OPEN,
    )

internal fun MovedPoint.toEntity(accountId: String) =
    UsagePointEntity(accountId, windowId, at, usedPercent, resetsAt)

internal fun MovedEvent.toEntity(accountId: String, provider: Provider): ResetEventEntity {
    val kind = checkNotNull(hubKind)
    val source = if (isFromHeadroom) ResetUseSource.Headroom else ResetUseSource.Elsewhere
    return ResetEventEntity(
        accountId = accountId,
        provider = provider.id,
        poolId = poolId,
        poolLabel = poolLabel,
        kind = kind.name,
        atEpochMs = at,
        expiresAtEpochMs = expiresAt,
        source = source.name.takeIf { kind == ResetEventKind.Used },
        givenBackSession = givenBack[LiveWindowKind.Session],
        givenBackDaily = givenBack[LiveWindowKind.Daily],
        givenBackWeekly = givenBack[LiveWindowKind.Weekly],
        givenBackMonthly = givenBack[LiveWindowKind.Monthly],
        givenBackEstimated = isEstimated,
        attemptKey = attemptKey,
        settled = isSettled,
    )
}
