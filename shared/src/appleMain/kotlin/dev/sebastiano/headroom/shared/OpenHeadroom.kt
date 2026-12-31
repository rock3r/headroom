package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.auth.AuthMethods
import dev.sebastiano.headroom.data.account.AccountQuotaFetcher
import dev.sebastiano.headroom.data.account.SyncedResetProvider
import dev.sebastiano.headroom.data.openHeadroomStorage
import dev.sebastiano.headroom.data.prefs.FileResetAttemptStore
import dev.sebastiano.headroom.hub.accounts.AuthRemoteSignInSteps
import dev.sebastiano.headroom.hub.accounts.FileHubState
import dev.sebastiano.headroom.hub.accounts.FileMoveStore
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.accounts.StoredRecords
import dev.sebastiano.headroom.hub.client.NetworkHubConnector
import dev.sebastiano.headroom.model.AppSettings
import dev.sebastiano.headroom.model.QuotaDisplay
import dev.sebastiano.headroom.model.ResetAttempts
import dev.sebastiano.headroom.quota.QuotaFetchers
import dev.sebastiano.headroom.quota.ResetClients
import dev.sebastiano.headroom.signin.AuthSignInSteps
import kotlin.time.Clock
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.io.IOException
import okio.IOException as FileException
import okio.Path.Companion.toPath

/**
 * Opens Headroom with its files in [directory], such as Application Support, and the sign-ins in
 * [secrets], the Keychain. Callbacks arrive on the main thread.
 *
 * @param deviceDirectory for the files that belong to this device only, so no backup may contain
 *   it: an old copy could say that the hub has not got the accounts yet.
 * @param onNewIds gets the IDs that moved accounts have on the hub, by their old ones. It can come
 *   more than once for the same accounts.
 */
public fun openHeadroom(
    directory: String,
    deviceDirectory: String,
    secrets: SecureValueStore,
    onNewIds: (Map<String, String>) -> Unit,
): Headroom = openHeadroom(directory, deviceDirectory, secrets, AppSettings(), onNewIds)

/** [openHeadroom] for the Mac app, which shows what is left until the user chooses otherwise. */
public fun openMacHeadroom(directory: String, secrets: SecureValueStore): Headroom =
    openHeadroom(directory, directory, secrets, MacDefaults, onNewIds = {})

internal val MacDefaults: AppSettings = AppSettings(quotaDisplay = QuotaDisplay.Left)

private fun openHeadroom(
    directory: String,
    deviceDirectory: String,
    secrets: SecureValueStore,
    defaults: AppSettings,
    onNewIds: (Map<String, String>) -> Unit,
): Headroom {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val storage = openHeadroomStorage(directory, scope, defaults)
    val tokenStore = SecureTokenStore(secrets)
    val authMethods = AuthMethods()
    val clients = ResetClients.create()
    val fetchers = QuotaFetchers.create()
    val fetcher =
        AccountQuotaFetcher(
            authMethods.credentialProvider(tokenStore),
            fetchers,
            clients,
        )
    val repository =
        storage.accounts(fetcher::fetch, Clock.System::now, scope) {
            storage.settings.settings.first().historyRetention
        }
    val attemptStore = FileResetAttemptStore(directory.toPath() / "reset-attempts.json")
    val attempts = ResetAttempts(store = attemptStore)
    val follows = MutableStateFlow(true)
    val parts =
        HeadroomParts(
            repository = repository,
            tokenStore = tokenStore,
            signInSteps = AuthSignInSteps(authMethods),
            remoteSignInSteps = AuthRemoteSignInSteps(authMethods),
            settings = storage.settings,
            alerts = storage.alertPreferences,
            resetEvents = storage.resetEvents(Clock.System::now),
            resetProvider =
                SyncedResetProvider(
                    accounts = { repository.current() },
                    fetcher = fetcher,
                    clients = clients,
                    attempts = attempts,
                ),
            quotaFetchers = fetchers,
            startZCode = { AuthSignInSteps(authMethods).startZCode() },
            startCursor = { AuthSignInSteps(authMethods).startCursor() },
            records = StoredRecords(tokenStore, storage, attempts) { attemptStore.checkForMove() },
            moveStore = FileMoveStore(deviceDirectory.toPath() / "move.json"),
            openHub = {
                HubLink(
                    NetworkHubConnector(),
                    SecureHubMemory(secrets),
                    FileHubState(deviceDirectory.toPath() / "hub-state.json"),
                    it,
                    follows,
                )
            },
            follows = follows,
            onNewIds = onNewIds,
            onClose = storage::close,
        )
    return Headroom(parts, scope)
}

private fun FileResetAttemptStore.checkForMove() {
    try {
        checkReadable()
    } catch (failure: FileException) {
        // On Apple's systems this is another class.
        throw IOException("Could not read the attempts", failure)
    }
}
