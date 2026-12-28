package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.data.db.AccountEntity
import dev.sebastiano.headroom.hub.protocol.MoveProblem
import dev.sebastiano.headroom.hub.protocol.MoveReceipt
import java.util.UUID

/**
 * Makes moved accounts the hub's own. Where the hub has an account already, it keeps its own
 * sign-ins, and gets the history and the attempts of the app. Run each function in a transaction.
 */
internal class MoveMerge(
    database: HubDatabase,
    private val seal: (StoredCredential, Long) -> ByteArray,
) {
    private val signIns = database.signInDao()
    private val moves = database.moveDao()
    private val attempts = database.resetAttemptDao()
    private val quotas = database.quotaDao()

    /** The hub's account that this one is, or null. */
    private suspend fun ownerOf(account: ReadableAccount): String? =
        account.signIn.identity?.let { signIns.idOf(it) }

    /**
     * Refuses an [account] that cannot move before the user has done something. An attempt of Z.AI
     * can only be finished with the ZCode sign-in that started it.
     */
    suspend fun check(account: ReadableAccount) {
        val needsLink =
            account.hasOpenAttempt && LinkedService.of(account.provider) == LinkedService.ZCode
        if (needsLink && linkFor(account, ownerOf(account)).isOther) {
            account.moved.refuse(MoveProblem.OtherLink)
        }
    }

    /**
     * @param busy the accounts for which the hub sends a request right now.
     * @param deviceName where the account comes from.
     */
    suspend fun activate(
        account: ReadableAccount,
        busy: Set<String>,
        deviceName: String,
    ): MoveReceipt {
        check(account)
        val owner = ownerOf(account)
        if (owner in busy) account.moved.refuse(MoveProblem.Busy)
        val link = linkFor(account, owner)
        val isUnsure = owner == null && mayBeKnown(account)
        val id = owner ?: UUID.randomUUID().toString().also { add(account, it, isUnsure) }
        val newLink = account.link?.takeIf { link == LinkFit.New }
        newLink?.let { saveSignIn(it.service.credentialId(id), it.signIn) }
        addHistory(account, id, deviceName)
        if (account.moved.needsCheck) moves.setUnchecked(UncheckedAccountEntity(id))
        return account.receipt.copy(
            hubId = id,
            hadSignIn = owner != null,
            keptLinks = if (link.isOther) account.moved.links.keys else emptySet(),
            isUnsure = isUnsure,
        )
    }

    private enum class LinkFit {
        New,
        Same,
        Other,
        /** Neither side has one. */
        None;

        val isOther: Boolean
            get() = this == Other
    }

    /** How the second sign-in fits to the hub's own one of the account [owner]. */
    private suspend fun linkFor(account: ReadableAccount, owner: String?): LinkFit {
        val service = LinkedService.of(account.provider) ?: return LinkFit.None
        val own =
            owner?.let { signIns.byId(service.credentialId(it)) }?.takeIf { it.sealed != null }
        val moved = account.link?.signIn
        return when {
            own == null && moved == null -> LinkFit.None
            own != null ->
                if (moved?.identity != null && moved.identity == own.identity) LinkFit.Same
                else LinkFit.Other
            // Each account of the service can be linked only once.
            moved?.identity?.let { signIns.idOf(it) } != null -> LinkFit.Other
            else -> LinkFit.New
        }
    }

    /** Whether the hub cannot tell this account from one that it has. */
    private suspend fun mayBeKnown(account: ReadableAccount): Boolean {
        val signIn = account.signIn
        val isUnclear = signIn.identity == null || signIn.tokens.kind == CredentialKind.ApiKey
        return signIns.known(account.provider.id).any { isUnclear || it.identity == null }
    }

    private suspend fun add(account: ReadableAccount, id: String, isUnsure: Boolean) {
        signIns.insertAccountLast(
            AccountEntity(
                id = id,
                provider = account.provider.id,
                label = account.moved.label,
                planLabel = null,
                fetchedAtEpochMs = null,
                lastError = null,
                nickname = account.moved.nickname,
            ),
        )
        saveSignIn(id, account.signIn, isUnsure)
    }

    private suspend fun saveSignIn(id: String, signIn: MovedTokens, isUnsure: Boolean = false) {
        val revision = (signIns.byId(id)?.revision ?: 0) + 1
        val sealed = seal(signIn.tokens.toCredential(id), revision)
        val identity = signIn.identity
        signIns.upsert(
            CredentialEntity(id, revision, sealed, identity = identity, unsure = isUnsure),
        )
    }

    private suspend fun addHistory(account: ReadableAccount, id: String, deviceName: String) {
        val moved = account.moved
        moves.addPoints(moved.points.map { it.toEntity(id) })
        val labels = moved.events.associate { it.poolId to it.poolLabel }
        moved.attempts.forEach {
            val known = attempts.byKey(it.key)
            // The hub knows more about an attempt that it has already.
            val new = it.toEntity(id, account.provider, labels[it.poolId] ?: it.poolId)
            attempts.save(known?.copy(accountId = id) ?: new)
        }
        val events =
            mergeResetEvents(
                own = moves.events(id),
                moved = moved.events.map { it.toEntity(id, account.provider) },
                hasResets = quotas.account(id)?.resetsJson != null,
            )
        events.replaced.forEach { moves.replace(it) }
        events.added.forEach { event ->
            val eventId = quotas.insertResetEvent(event)
            if (event.attemptKey == null) moves.markMoved(MovedEventEntity(eventId, deviceName))
        }
    }
}

/** What arrived of this account. */
internal val ReadableAccount.receipt: MoveReceipt
    get() =
        MoveReceipt(
            id = moved.id,
            links = moved.links.keys,
            points = moved.points.size,
            events = moved.events.size,
            attempts = moved.attempts.size,
        )
