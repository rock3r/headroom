package dev.sebastiano.headroom.hub.server

import dev.sebastiano.headroom.auth.TokenStore
import java.io.IOException

/**
 * Finds out which subscriptions the accounts are for that an earlier hub saved without knowing it.
 * Without that, a device that moves the same account would add it a second time.
 */
internal class MissingIdentities(
    private val dao: CredentialDao,
    private val tokens: TokenStore,
    private val identity: AccountIdentity,
) {
    suspend fun find() {
        dao.withoutIdentity().forEach { id -> identityOf(id)?.let { dao.setIdentity(id, it) } }
    }

    /** A sign-in that cannot be read shows that in other places. The hub starts all the same. */
    private suspend fun identityOf(accountId: String): String? =
        try {
            tokens.load(accountId)?.let(identity::of)
        } catch (_: IOException) {
            null
        }
}
