package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.openHeadroomStorage
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubMemory
import dev.sebastiano.headroom.hub.accounts.ForgetfulHubState
import dev.sebastiano.headroom.hub.accounts.HubLink
import dev.sebastiano.headroom.hub.client.NetworkHubConnector
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Opens a Headroom to look at and play with: see [sampleParts]. The settings and the alert switches
 * go in [directory], which should be a new, temporary one, and the made-up sign-ins in [secrets].
 *
 * It can pair with a real hub, but only with one that runs on this Mac. With a [hubMoment], one of
 * the [hubMomentNames], it shows that moment instead and contacts nothing.
 */
public fun openSampleHeadroom(
    directory: String,
    secrets: SecureValueStore,
    hubMoment: String?,
): Headroom {
    val moment = hubMoment?.let(HubMoment::named)
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val storage = openHeadroomStorage(directory, scope, MacDefaults)
    val parts =
        sampleParts(
            tokenStore = SecureTokenStore(secrets),
            settings = storage.settings,
            alerts = storage.alertPreferences,
            openHub = {
                if (moment != null) sampleHub(moment, it)
                else
                    HubLink(
                        LocalOnlyConnector(NetworkHubConnector()),
                        ForgetfulHubMemory(),
                        ForgetfulHubState(),
                        it,
                    )
            },
            onClose = storage::close,
        )
    return Headroom(parts, scope)
}
