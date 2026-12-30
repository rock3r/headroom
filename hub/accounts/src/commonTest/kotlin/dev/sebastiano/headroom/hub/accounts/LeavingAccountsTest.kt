package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.model.Account
import dev.sebastiano.headroom.model.AccountState
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.QuotaSnapshot
import dev.sebastiano.headroom.model.QuotaWindow
import dev.sebastiano.headroom.model.UsagePoint
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.emptyFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.io.IOException

class LeavingAccountsTest {
    private val signedOut = mutableListOf<String>()

    private fun leaving(onNewIds: suspend (Map<String, String>) -> Unit) =
        LeavingAccounts(NoAccounts, NoAlerts, onNewIds) { signedOut += it }

    @Test
    fun `the rest of the app hears of the new IDs before the old accounts go`() = runTest {
        val heard = mutableListOf<Map<String, String>>()
        val leaving = leaving {
            assertEquals(emptyList(), signedOut)
            heard += it
        }
        leaving.remove(listOf("a", "b"), mapOf("a" to "hub-a"))
        assertEquals(listOf(mapOf("a" to "hub-a")), heard)
        assertEquals(listOf("a", "b"), signedOut)
        leaving.remove(listOf("c"), emptyMap())
        assertEquals(1, heard.size)
    }

    @Test
    fun `the old sign-ins go also when the new IDs could not be saved`() = runTest {
        val left = leaving { throw IOException("No space") }.remove(listOf("a"), mapOf("a" to "b"))
        assertEquals(emptyList(), left)
        assertEquals(listOf("a"), signedOut)
    }
}

private object NoAccounts : AccountsRepository {
    override val accounts: StateFlow<List<AccountState>> = MutableStateFlow(emptyList())

    override suspend fun current(): List<AccountState> = emptyList()

    override suspend fun refresh(accountId: String?) = Unit

    override fun history(accountId: String, windowId: String): Flow<List<UsagePoint>> = emptyFlow()

    override suspend fun addAccount(account: Account) = Unit

    override suspend fun storeSnapshot(snapshot: QuotaSnapshot) = Unit

    override suspend fun removeAccount(accountId: String) = Unit

    override suspend fun renameAccount(accountId: String, nickname: String?) = Unit

    override suspend fun relabelAccount(accountId: String, label: String) = Unit

    override suspend fun reorderAccounts(orderedIds: List<String>) = Unit
}

private object NoAlerts : AlertPreferences {
    override fun isEnabled(accountId: String, window: QuotaWindow): Flow<Boolean> = flowOf(true)

    override suspend fun setEnabled(accountId: String, windowId: String, enabled: Boolean) = Unit
}
