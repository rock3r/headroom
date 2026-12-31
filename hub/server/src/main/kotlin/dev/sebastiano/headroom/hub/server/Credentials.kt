package dev.sebastiano.headroom.hub.server

import androidx.room3.Dao
import androidx.room3.Entity
import androidx.room3.Index
import androidx.room3.PrimaryKey
import androidx.room3.Query
import androidx.room3.Transaction
import androidx.room3.Upsert
import androidx.sqlite.SQLiteException
import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.auth.CredentialCodec
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.TokenStore
import java.io.IOException

/**
 * One account's sign-in at its provider.
 *
 * @property revision only grows. The row stays after a sign-out, so that it can.
 * @property sealed the tokens, encrypted by [SecretBox]. Null after a sign-out.
 * @property refreshing whether a refresh has started, and its result is not saved.
 * @property identity says which subscription this is: see [AccountIdentity]. Null when nobody
 *   knows.
 * @property unsure whether the user could not say that this is no account that the hub already had.
 *   The hub then uses no resets for it.
 */
@Entity(tableName = "credentials", indices = [Index(value = ["identity"], unique = true)])
internal class CredentialEntity(
    @PrimaryKey val id: String,
    val revision: Long,
    val sealed: ByteArray?,
    val refreshing: Boolean = false,
    val identity: String? = null,
    val unsure: Boolean = false,
)

@Dao
internal interface CredentialDao {
    @Query("SELECT * FROM credentials WHERE id = :id")
    suspend fun byId(id: String): CredentialEntity?

    @Upsert suspend fun upsert(credential: CredentialEntity)

    @Query(
        "UPDATE credentials SET sealed = NULL, refreshing = 0, identity = NULL, unsure = 0 " +
            "WHERE id = :id",
    )
    suspend fun clear(id: String)

    @Query(
        "UPDATE credentials SET refreshing = :refreshing WHERE id = :id AND revision = :revision",
    )
    suspend fun setRefreshing(id: String, revision: Long, refreshing: Boolean)

    /** The accounts of which the hub does not know the subscription. */
    @Query(
        "SELECT accounts.id FROM accounts JOIN credentials ON credentials.id = accounts.id " +
            "WHERE identity IS NULL AND sealed IS NOT NULL",
    )
    suspend fun withoutIdentity(): List<String>

    /** Saves the [identity] of an account that has none, unless another one has it already. */
    @Query(
        "UPDATE credentials SET identity = :identity WHERE id = :id AND identity IS NULL " +
            "AND NOT EXISTS (SELECT 1 FROM credentials WHERE identity = :identity)",
    )
    suspend fun setIdentity(id: String, identity: String)

    /** Saves what [seal] makes for the next revision, unless [expected] is not the saved one. */
    @Transaction
    suspend fun replace(id: String, expected: Long?, seal: (Long) -> ByteArray): Long? {
        val saved = byId(id)
        if (saved?.takeIf { it.sealed != null }?.revision != expected) return null
        val revision = (saved?.revision ?: 0) + 1
        val identity = saved?.identity
        val unsure = saved?.unsure ?: false
        upsert(CredentialEntity(id, revision, seal(revision), false, identity, unsure))
        return revision
    }

    /** Says whether an earlier refresh of this revision had started already, and did not end. */
    @Transaction
    suspend fun startRefresh(id: String, revision: Long): Boolean {
        val interrupted = byId(id)?.let { it.revision == revision && it.refreshing } ?: false
        setRefreshing(id, revision, refreshing = true)
        return interrupted
    }
}

/** Keeps the sign-ins in the hub's database. They are encrypted before they get there. */
internal class HubTokenStore(private val dao: CredentialDao, private val box: SecretBox) :
    TokenStore {
    override suspend fun load(accountId: String): StoredCredential? = storage {
        val saved = dao.byId(accountId)
        val sealed = saved?.sealed ?: return@storage null
        val plain =
            box.open(SecretType.Credential, accountId, sealed)
                ?: throw IOException("The saved sign-in of $accountId cannot be opened")
        CredentialCodec.decode(plain.decodeToString()).copy(revision = saved.revision)
    }

    override suspend fun save(
        credential: StoredCredential,
        expectedRevision: Long?,
    ): StoredCredential? = storage {
        dao.replace(credential.accountId, expectedRevision) { seal(credential, it) }
            ?.let { credential.copy(revision = it) }
    }

    /** Encrypts [credential] as its [revision]. */
    fun seal(credential: StoredCredential, revision: Long): ByteArray {
        val text = CredentialCodec.encode(credential.copy(revision = revision))
        return box.seal(SecretType.Credential, credential.accountId, text.encodeToByteArray())
    }

    override suspend fun delete(accountId: String) {
        storage { dao.clear(accountId) }
    }

    /**
     * Whether the last refresh of this sign-in had no clear end: the hub stopped, could not save,
     * or got no answer that it could read. The provider may have replaced its tokens then. If it
     * refuses them now, that is the reason.
     */
    suspend fun wasInterrupted(accountId: String): Boolean =
        storage { dao.byId(accountId)?.refreshing } ?: false

    /**
     * Runs one [refresh] of [credential]. That it has started is saved before the provider hears of
     * it, and stays until new tokens are saved or the provider has said no.
     *
     * After an interrupted refresh the old tokens get another try, because the provider may never
     * have got the first request.
     */
    suspend fun <T> refreshing(credential: StoredCredential, refresh: suspend () -> T): T {
        val (id, revision) = credential.accountId to credential.revision
        val interrupted = storage { dao.startRefresh(id, revision) }
        try {
            return refresh()
        } catch (error: AuthException.Rejected) {
            // Any other failure can hide an answer that had new tokens.
            if (error.requiresSignIn && !interrupted)
                storage { dao.setRefreshing(id, revision, refreshing = false) }
            throw error
        }
    }

    /** The callers know what to do when a store fails with an [IOException]. */
    private inline fun <T> storage(block: () -> T): T =
        try {
            block()
        } catch (error: SQLiteException) {
            throw IOException("The hub's database does not work", error)
        }
}
