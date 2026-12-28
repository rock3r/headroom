package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.Transaction
import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.data.db.AccountEntity
import dev.sebastiano.headroom.data.db.AccountOrderDao
import kotlinx.coroutines.flow.Flow

/** What the user says when the hub cannot know if a sign-in is for one of its accounts. */
internal enum class SameAccount {
    No,
    Unsure,
}

/**
 * A finished sign-in at a provider.
 *
 * @property tokens what the provider gave, or the API key.
 * @property accountId the account that gets it, or null for a new account.
 * @property isChosen whether the user said that [accountId] is right, although the identity is
 *   another one. A new API key always has another one.
 * @property answer null when nobody has asked the user yet.
 * @property isAllowed whether the device or browser that started it may still use the hub.
 */
internal class FinishedSignIn(
    val tokens: TokenSet,
    val identity: String?,
    val accountId: String? = null,
    val isChosen: Boolean = false,
    val answer: SameAccount? = null,
    val isAllowed: suspend () -> Boolean,
    val seal: (StoredCredential, Long) -> ByteArray,
) {
    val isApiKey: Boolean
        get() = tokens.kind == CredentialKind.ApiKey
}

/** An account that the hub has, with what tells it apart from others. */
internal data class KnownAccount(
    val id: String,
    val label: String,
    val nickname: String?,
    val identity: String?,
) {
    val name: String
        get() = nickname ?: label
}

/**
 * What the hub knows about a sign-in without decrypting it: see [CredentialEntity], and
 * [UncheckedAccountEntity] for [needsCheck].
 */
internal data class CredentialMarks(
    val id: String,
    val unsure: Boolean,
    val refreshing: Boolean,
    val needsCheck: Boolean,
)

internal sealed interface SavedSignIn {
    class Done(val accountId: String, val isNew: Boolean) : SavedSignIn

    /** The new sign-in may be for one of these [accounts]. Only the user knows. */
    class Ask(val accounts: List<KnownAccount>) : SavedSignIn

    /** It is not for the account that was asked for. It is for [owner], when that is known. */
    class Another(val owner: KnownAccount?) : SavedSignIn

    /** The account, or the device that asked, is not there any more. */
    data object Gone : SavedSignIn
}

/** Saves an account together with its sign-in, or nothing. */
@Dao
internal interface SignInDao : AccountOrderDao, CredentialDao {
    @Query(
        "SELECT accounts.id, label, nickname, identity FROM accounts " +
            "LEFT JOIN credentials ON credentials.id = accounts.id " +
            "WHERE provider = :provider ORDER BY position, accounts.rowid",
    )
    suspend fun known(provider: String): List<KnownAccount>

    /** The accounts of [provider], each with the identity of its linked sign-in. */
    @Query(
        "SELECT accounts.id, label, nickname, identity FROM accounts " +
            "LEFT JOIN credentials ON credentials.id = accounts.id || :suffix " +
            "WHERE provider = :provider",
    )
    suspend fun linked(provider: String, suffix: String): List<KnownAccount>

    /** The credential with this [identity]: the account's ID, or that of a linked sign-in. */
    @Query("SELECT id FROM credentials WHERE identity = :identity")
    suspend fun idOf(identity: String): String?

    @Query(
        "SELECT id, unsure, refreshing, " +
            "id IN (SELECT accountId FROM unchecked_accounts) AS needsCheck FROM credentials",
    )
    fun observeMarks(): Flow<List<CredentialMarks>>

    @Query("UPDATE credentials SET unsure = 0 WHERE id = :id") suspend fun setSure(id: String)

    @Query("UPDATE accounts SET label = :label WHERE id = :id")
    suspend fun relabel(id: String, label: String)

    @Query("DELETE FROM accounts WHERE id = :id") suspend fun deleteAccount(id: String)

    @Transaction
    suspend fun remove(accountId: String, credentialIds: List<String>) {
        credentialIds.forEach { clear(it) }
        deleteAccount(accountId)
    }

    /** Checks and saves in one transaction, so two sign-ins at once cannot make two accounts. */
    @Transaction
    suspend fun save(signIn: FinishedSignIn, newId: String): SavedSignIn {
        if (!signIn.isAllowed()) return SavedSignIn.Gone
        val known = known(signIn.tokens.provider.id)
        val owner = known.find { it.identity != null && it.identity == signIn.identity }
        val old =
            if (signIn.accountId == null) owner
            else known.find { it.id == signIn.accountId } ?: return SavedSignIn.Gone
        val problem =
            if (signIn.accountId == null) signIn.question(known, owner)
            else SavedSignIn.Another(owner).takeUnless { old != null && signIn.fits(old, owner) }
        return problem ?: write(signIn, old, newId)
    }

    /**
     * Saves a second sign-in of the account [FinishedSignIn.accountId]. A new one must be for the
     * same account of the [service] as before, because an attempt that is not clear belongs to it.
     */
    @Transaction
    suspend fun link(signIn: FinishedSignIn, service: LinkedService): SavedSignIn {
        if (!signIn.isAllowed()) return SavedSignIn.Gone
        val known = linked(service.provider.id, service.credentialId(""))
        val account = known.find { it.id == signIn.accountId } ?: return SavedSignIn.Gone
        val owner = known.find { it.identity != null && it.identity == signIn.identity }
        val isOther = owner == null && account.identity != null
        if (isOther || owner != null && owner.id != account.id) return SavedSignIn.Another(owner)
        val id = service.credentialId(account.id)
        val revision = (byId(id)?.revision ?: 0) + 1
        val sealed = signIn.seal(signIn.tokens.toCredential(id), revision)
        upsert(CredentialEntity(id, revision, sealed, identity = signIn.identity))
        return SavedSignIn.Done(account.id, isNew = false)
    }

    private suspend fun write(
        signIn: FinishedSignIn,
        old: KnownAccount?,
        newId: String,
    ): SavedSignIn {
        val id = old?.id ?: newId
        if (old == null) insertAccountLast(newAccount(id, signIn.tokens))
        else signIn.tokens.label?.let { relabel(id, it) }
        val saved = byId(id)
        val revision = (saved?.revision ?: 0) + 1
        upsert(
            CredentialEntity(
                id = id,
                revision = revision,
                sealed = signIn.seal(signIn.tokens.toCredential(id), revision),
                identity = signIn.identity ?: saved?.identity,
                unsure = saved?.unsure ?: (signIn.answer == SameAccount.Unsure),
            ),
        )
        return SavedSignIn.Done(id, isNew = old == null)
    }

    private fun newAccount(id: String, tokens: TokenSet) =
        AccountEntity(
            id = id,
            provider = tokens.provider.id,
            label = tokens.label ?: tokens.provider.displayName,
            planLabel = null,
            fetchedAtEpochMs = null,
            lastError = null,
        )
}

/** What to ask before this becomes a new account, or null. [owner] is the same account for sure. */
private fun FinishedSignIn.question(known: List<KnownAccount>, owner: KnownAccount?): SavedSignIn? {
    if (owner != null || answer != null) return null
    val unclear = known.filter { isApiKey || identity == null || it.identity == null }
    return if (unclear.isEmpty()) null else SavedSignIn.Ask(unclear)
}

/** Whether this can be the new sign-in of [account]. The identity belongs to [owner], or nobody. */
private fun FinishedSignIn.fits(account: KnownAccount, owner: KnownAccount?): Boolean {
    if (owner != null) return owner.id == account.id
    return identity == null || account.identity == null || isChosen || isApiKey
}
