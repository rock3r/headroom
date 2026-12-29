package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.StoredCredential
import dev.sebastiano.headroom.data.HeadroomStorage
import dev.sebastiano.headroom.data.StoredHistory
import dev.sebastiano.headroom.data.prefs.FileResetAttemptStore
import dev.sebastiano.headroom.model.ResetAttempt
import dev.sebastiano.headroom.model.ResetAttempts
import kotlinx.io.IOException
import okio.IOException as FileException

/** The [AccountRecords] of the real app. */
internal class StoredRecords(
    private val signIns: SecureTokenStore,
    private val storage: HeadroomStorage,
    private val attemptStore: FileResetAttemptStore,
    private val attempts: ResetAttempts,
) : AccountRecords {
    override suspend fun signIn(id: String): StoredCredential? = signIns.loadForSure(id)

    override suspend fun history(accountId: String): StoredHistory = storage.historyOf(accountId)

    override suspend fun attempts(accountId: String): List<ResetAttempt> {
        try {
            attemptStore.checkReadable()
        } catch (failure: FileException) {
            // On Apple's systems this is another class.
            throw IOException("Could not read the attempts", failure)
        }
        return attempts.of(accountId)
    }
}
