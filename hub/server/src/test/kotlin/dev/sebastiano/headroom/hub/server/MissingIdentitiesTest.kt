package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.data.db.AccountEntity
import dev.sebastiano.headroom.model.Provider
import java.nio.file.Path
import java.util.Base64
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

class MissingIdentitiesTest {
    @TempDir lateinit var folder: Path
    private val box = SecretBox(ByteArray(MASTER_KEY_BYTES))
    private lateinit var database: HubDatabase
    private lateinit var tokens: HubTokenStore
    private val identity = AccountIdentity(box)

    @BeforeTest
    fun open() {
        database = HubDatabase.open(folder)
        tokens = HubTokenStore(database.credentialDao(), box)
    }

    @AfterTest
    fun close() {
        database.close()
    }

    private fun accessToken(user: String): String {
        val claims = """{"user_id":"$user"}""".encodeToByteArray()
        return "e30.${Base64.getUrlEncoder().withoutPadding().encodeToString(claims)}.sig"
    }

    /** As an earlier hub saved it. */
    private suspend fun add(id: String, accessToken: String) {
        val account =
            AccountEntity(
                id = id,
                provider = Provider.Kimi.id,
                label = "Kimi Code",
                planLabel = null,
                fetchedAtEpochMs = null,
                lastError = null,
            )
        database.signInDao().insertAccountLast(account)
        val signIn =
            StoredCredential(Provider.Kimi, id, CredentialKind.OAuth, accessToken, "refresh", null)
        assertNotNull(tokens.save(signIn, expectedRevision = null))
        assertNull(identityOf(id))
    }

    private suspend fun identityOf(id: String) = database.credentialDao().byId(id)?.identity

    private suspend fun find() =
        MissingIdentities(database.credentialDao(), tokens, identity).find()

    @Test
    fun `an account from an earlier hub is the one that a device moves`() = runTest {
        add("old", accessToken("test-user"))
        find()
        val moved =
            TokenSet(
                provider = Provider.Kimi,
                kind = CredentialKind.OAuth,
                accessToken = "another token",
                refreshToken = "refresh",
                expiresAt = null,
                providerAccountId = "test-user",
            )
        assertEquals("old", database.signInDao().idOf(assertNotNull(identity.of(moved))))
    }

    @Test
    fun `only one of two accounts for one subscription gets the identity`() = runTest {
        add("first", accessToken("test-user"))
        add("second", accessToken("test-user"))
        find()
        assertEquals(1, listOf("first", "second").count { identityOf(it) != null })
    }

    @Test
    fun `a token that names nobody changes nothing`() = runTest {
        add("old", "opaque")
        find()
        assertNull(identityOf("old"))
    }
}
