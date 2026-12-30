package dev.sebastiano.headroom.data

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import dev.sebastiano.headroom.auth.CredentialKind
import dev.sebastiano.headroom.auth.InMemoryTokenStore
import dev.sebastiano.headroom.auth.TokenSet
import dev.sebastiano.headroom.hub.accounts.FileMoveStore
import dev.sebastiano.headroom.hub.accounts.MovePhase
import dev.sebastiano.headroom.hub.accounts.SavedMove
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.QuotaErrorKind
import dev.sebastiano.headroom.model.QuotaResult
import dev.sebastiano.headroom.quota.ProviderCredentials
import dev.sebastiano.headroom.quota.QuotaFetcher
import dev.sebastiano.headroom.quota.QuotaFetchers
import java.io.File
import java.io.IOException
import kotlin.test.AfterTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.runTest
import okio.Path.Companion.toOkioPath
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

/** The data layer while its accounts are on their way to a hub. */
@RunWith(RobolectricTestRunner::class)
class DataGraphMoveTest {
    private val context = ApplicationProvider.getApplicationContext<Context>()
    private val file = File(context.noBackupFilesDir, "move.json")
    private val fetcher =
        object : QuotaFetcher {
            var calls = 0

            override val provider = Provider.Claude

            override suspend fun fetch(credentials: ProviderCredentials): QuotaResult {
                calls++
                return QuotaResult.Failure(QuotaErrorKind.Network, "No network")
            }
        }
    private val tokens = TokenSet(Provider.Claude, CredentialKind.OAuth, "token", "refresh", null)
    private var graph: DataGraph? = null

    private fun TestScope.open(): DataGraph =
        DataGraph(
                context,
                backgroundScope,
                tokenStore = InMemoryTokenStore(),
                quotaFetchers = QuotaFetchers(listOf(fetcher)),
                hubContext = backgroundScope.coroutineContext,
            )
            .also { graph = it }

    @AfterTest
    fun close() {
        graph?.close()
        file.delete()
    }

    @Test
    fun `without a move the app signs in and syncs`() = runTest {
        val graph = open()
        graph.saveSignIn { complete(tokens) }
        assertEquals(1, fetcher.calls)
        graph.repository.refresh()
        assertEquals(2, fetcher.calls)
    }

    @Test
    fun `nothing contacts a provider after a restart during a move`() = runTest {
        FileMoveStore(file.toOkioPath()).save(SavedMove(MovePhase.CommitPending, "id", "hub"))
        val graph = open()
        graph.repository.refresh()
        assertFailsWith<IOException> { graph.saveSignIn { complete(tokens) } }
        assertEquals(0, fetcher.calls)
        assertFalse(graph.accountMoves.canLeaveHub)
    }
}
