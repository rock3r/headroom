package dev.sebastiano.headroom.data.hub

import android.content.Context
import dev.sebastiano.headroom.data.account.CredentialCipher
import dev.sebastiano.headroom.hub.accounts.FileHubState
import dev.sebastiano.headroom.hub.accounts.FileMoveStore
import dev.sebastiano.headroom.hub.accounts.HubAccounts
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.accounts.HubOrOwnLinkedSignIn
import dev.sebastiano.headroom.hub.accounts.HubOrOwnSignIn
import dev.sebastiano.headroom.hub.accounts.HubServiceSignIn
import dev.sebastiano.headroom.hub.accounts.HubSignIn
import dev.sebastiano.headroom.hub.accounts.LinkedServiceOnHub
import dev.sebastiano.headroom.hub.accounts.MoveKeeper
import dev.sebastiano.headroom.hub.accounts.RemoteSignInSteps
import dev.sebastiano.headroom.hub.client.HubConnector
import dev.sebastiano.headroom.hub.client.HubRequest
import dev.sebastiano.headroom.signin.LinkedSignIn
import dev.sebastiano.headroom.signin.SignInController
import java.io.File
import kotlin.time.Duration.Companion.seconds
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transformLatest
import kotlinx.coroutines.launch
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

    /** Closed or open from the first moment, so this comes before anything that uses a sign-in. */
    public val moves: MoveKeeper =
        MoveKeeper(FileMoveStore(File(context.noBackupFilesDir, "move.json").toOkioPath()))

    public val accounts: HubAccounts = HubAccounts(link.live, scope)

    /** The user has looked at the resets of these accounts, which a device moved to the hub. */
    public fun confirmResets(accountIds: List<String>) {
        scope.launch { accountIds.forEach { link.live.send(HubRequest.ConfirmResets(it)) } }
    }

    /** Signs in on the hub while there is one, and with this device's [own] sign-in without it. */
    public fun signIn(steps: RemoteSignInSteps, own: SignInController): SignInController =
        HubOrOwnSignIn(HubSignIn(steps, scope, link.live::signIn), own, scope) {
            accounts.signInPlace
        }

    /** The same for the second sign-in to [service] that an account's data needs. */
    public fun signInTo(
        service: LinkedServiceOnHub,
        steps: RemoteSignInSteps,
        own: LinkedSignIn,
    ): LinkedSignIn =
        HubOrOwnLinkedSignIn(
            HubServiceSignIn(
                service,
                isPage = { steps.isPageOf(service, it) },
                scope,
                read = accounts::synced,
                returnToApp = steps::bringAppToFront,
                hub = link.live::signIn,
            ),
            own,
            scope,
        ) {
            accounts.signInPlace
        }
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
