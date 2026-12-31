package dev.sebastiano.headroom.hub.accounts

import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.auth.TokenStore
import dev.sebastiano.headroom.data.HeadroomStorage
import dev.sebastiano.headroom.data.StoredHistory
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttempts

/**
 * The [AccountRecords] of a real app.
 *
 * @param checkAttempts throws a [kotlinx.io.IOException] when the attempts are there and cannot be
 *   read. Without it, a damaged file would look like an app that never used a reset.
 */
public class StoredRecords(
    private val signIns: TokenStore,
    private val storage: HeadroomStorage,
    private val attempts: ResetAttempts,
    private val checkAttempts: () -> Unit,
) : AccountRecords {
    override suspend fun signIn(id: String): StoredCredential? = signIns.loadForSure(id)

    override suspend fun signInQuietly(id: String): StoredCredential? = signIns.load(id)

    override suspend fun history(accountId: String): StoredHistory = storage.historyOf(accountId)

    override suspend fun attempts(accountId: String): List<ResetAttempt> {
        checkAttempts()
        return attempts.of(accountId)
    }
}
