package dev.sebastiano.headroom.data.hub

import android.content.Context
import dev.sebastiano.headroom.data.account.CredentialCipher
import dev.sebastiano.headroom.hub.accounts.FileHubState
import dev.sebastiano.headroom.hub.accounts.HubAccounts
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.client.HubConnector
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import okio.Path.Companion.toOkioPath

/**
 * The hub that this phone is connected to, if any. Call [link] on the thread of the scope.
 *
 * @param isVisible whether the user can see the app. Only then does it stay connected.
 * @param scope one thread only.
 */
public class AppHub
internal constructor(
    context: Context,
    cipher: CredentialCipher,
    connector: HubConnector,
    isVisible: StateFlow<Boolean>,
    internal val scope: CoroutineScope,
) {
    public val link: HubLink =
        HubLink(
            connector = connector,
            memory = EncryptedHubMemory(File(context.noBackupFilesDir, "hub"), cipher),
            keeper = FileHubState(File(context.noBackupFilesDir, "hub-state.json").toOkioPath()),
            scope = scope,
            follows = isVisible.lingering(scope),
        )

    public val accounts: HubAccounts = HubAccounts(link.live, scope)
}

/** Stays true for a moment, because Android hides an app briefly when the screen turns. */
@OptIn(ExperimentalCoroutinesApi::class)
internal fun StateFlow<Boolean>.lingering(scope: CoroutineScope): StateFlow<Boolean> =
    transformLatest { isVisible ->
        if (!isVisible) delay(moment)
        emit(isVisible)
    }
    .stateIn(scope, SharingStarted.Eagerly, value)

private val moment = 5.seconds
