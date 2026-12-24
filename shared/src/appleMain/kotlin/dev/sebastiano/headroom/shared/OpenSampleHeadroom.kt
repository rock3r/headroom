package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.openHeadroomStorage
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

/**
 * Opens a Headroom to look at and play with: see [sampleParts]. The settings and the alert switches
 * go in [directory], which should be a new, temporary one, and the made-up sign-ins in [secrets].
 */
public fun openSampleHeadroom(directory: String, secrets: SecureValueStore): Headroom {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    val storage = openHeadroomStorage(directory, scope, MacDefaults)
    val parts =
        sampleParts(
            tokenStore = SecureTokenStore(secrets),
            settings = storage.settings,
            alerts = storage.alertPreferences,
            onClose = storage::close,
        )
    return Headroom(parts, scope)
}
