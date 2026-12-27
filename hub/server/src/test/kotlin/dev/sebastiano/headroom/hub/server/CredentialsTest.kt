package dev.sebastiano.headroom.hub.server

import androidx.room3.useWriterConnection
import dev.sebastiano.headroom.auth.AuthException
import dev.sebastiano.headroom.auth.StoredCredential
import java.io.IOException
import java.nio.file.Files
import java.nio.file.Path
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue
import kotlinx.coroutines.test.runTest
import org.junit.jupiter.api.io.TempDir

class CredentialsTest {
    @TempDir lateinit var folder: Path
    private lateinit var database: HubDatabase
    private lateinit var tokens: HubTokenStore

    @BeforeTest
    fun open() {
        database = HubDatabase.open(folder)
        tokens = HubTokenStore(database.credentialDao(), SecretBox(ByteArray(MASTER_KEY_BYTES)))
    }

    @AfterTest
    fun close() {
        database.close()
    }

    @Test
    fun `gives back what it saved`() = runTest {
        val saved = assertNotNull(tokens.save(credential(), expectedRevision = null))
        assertEquals(1, saved.revision)
        assertEquals(credential().copy(revision = 1), saved)
        assertEquals(saved, tokens.load(ACCOUNT))
        assertNull(tokens.load("other"))
    }

    @Test
    fun `saves only over the revision that the caller knows`() = runTest {
        val first = assertNotNull(tokens.save(credential(), expectedRevision = null))
        assertNull(tokens.save(credential("late"), expectedRevision = null))
        val second = assertNotNull(tokens.save(credential("new"), first.revision))
        assertNull(tokens.save(credential("late"), first.revision))
        assertEquals(second, tokens.load(ACCOUNT))
    }

    @Test
    fun `revisions go on after a sign-out`() = runTest {
        val first = assertNotNull(tokens.save(credential(), expectedRevision = null))
        tokens.delete(ACCOUNT)
        assertNull(tokens.load(ACCOUNT))
        assertNull(tokens.save(credential("late"), first.revision))
        val again = assertNotNull(tokens.save(credential("new"), expectedRevision = null))
        assertEquals(2, again.revision)
    }

    @Test
    fun `no file has the tokens`() = runTest {
        tokens.save(credential(), expectedRevision = null)
        val files = Files.list(folder).use { files -> files.map(Files::readAllBytes).toList() }
        assertTrue(files.isNotEmpty())
        files.forEach { file ->
            listOf("access-1", REFRESH_TOKEN).forEach {
                assertFalse(file.contains(it.encodeToByteArray().toList()))
            }
        }
    }

    @Test
    fun `tokens that somebody moved to another account do not open`() = runTest {
        tokens.save(credential(), expectedRevision = null)
        val sealed = assertNotNull(database.credentialDao().byId(ACCOUNT)).sealed
        database.credentialDao().upsert(CredentialEntity("other", 1, sealed))
        assertFailsWith<IOException> { tokens.load("other") }
    }

    @Test
    fun `knows of a refresh that never ended`() = runTest {
        val saved = assertNotNull(tokens.save(credential(), expectedRevision = null))
        assertFalse(tokens.wasInterrupted(ACCOUNT))
        // Not an answer of the provider: this stands for a hub that stops.
        assertFailsWith<IllegalStateException> { tokens.refreshing(saved) { error("stopped") } }
        assertTrue(tokens.wasInterrupted(ACCOUNT))
        // The reason stays when the provider refuses the old tokens after that.
        refuse(saved)
        assertTrue(tokens.wasInterrupted(ACCOUNT))
        tokens.save(credential("new"), saved.revision)
        assertFalse(tokens.wasInterrupted(ACCOUNT))
    }

    @Test
    fun `a refresh that the provider refuses was not interrupted`() = runTest {
        val saved = assertNotNull(tokens.save(credential(), expectedRevision = null))
        refuse(saved)
        assertFalse(tokens.wasInterrupted(ACCOUNT))
    }

    @Test
    fun `an answer that got lost may have had the new tokens`() = runTest {
        val saved = assertNotNull(tokens.save(credential(), expectedRevision = null))
        listOf(
                AuthException.Network("no answer"),
                AuthException.InvalidResponse("unreadable"),
                AuthException.Rejected(502, null, "bad gateway"),
            )
            .forEach { failure ->
                assertFailsWith<AuthException> { tokens.refreshing(saved) { throw failure } }
                assertTrue(tokens.wasInterrupted(ACCOUNT), "$failure")
                database.credentialDao().setRefreshing(ACCOUNT, saved.revision, refreshing = false)
            }
    }

    @Test
    fun `a database that refuses to save is an error that the callers expect`() = runTest {
        database.useWriterConnection { connection ->
            connection.usePrepared(
                "CREATE TRIGGER full BEFORE INSERT ON credentials " +
                    "BEGIN SELECT RAISE(ABORT, 'full'); END",
            ) {
                it.step()
            }
        }
        assertFailsWith<IOException> { tokens.save(credential(), expectedRevision = null) }
    }

    private suspend fun refuse(credential: StoredCredential) {
        assertFailsWith<AuthException.Rejected> {
            tokens.refreshing(credential) {
                throw AuthException.Rejected(400, "invalid_grant", "no")
            }
        }
    }
}
