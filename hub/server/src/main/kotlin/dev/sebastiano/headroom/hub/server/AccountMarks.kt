package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.TokenStore
import dev.sebastiano.headroom.auth.markFor
import java.io.IOException

/** Gives the accounts the marks with which a device finds its own ones: see [markFor]. */
internal class AccountMarks(private val tokens: TokenStore, private val hubId: String) {
    suspend fun mark(accounts: List<HubAccount>): List<HubAccount> = accounts.map {
        it.copy(mark = markOf(it.state.account.id))
    }

    /** An account without a mark only looks new to a device, so this is no reason to stop. */
    private suspend fun markOf(accountId: String): String? =
        try {
            tokens.load(accountId)?.markFor(hubId)
        } catch (_: IOException) {
            null
        }
}
