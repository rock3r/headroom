package dev.sebastiano.headroom.ui.hub

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.LocalContext
import androidx.core.net.toUri
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import dev.sebastiano.headroom.hub.HubReach
import dev.sebastiano.headroom.hub.HubScanner
import dev.sebastiano.headroom.hub.PlayHubScanner
import dev.sebastiano.headroom.hub.client.HubController
import dev.sebastiano.headroom.hub.client.HubFailure
import dev.sebastiano.headroom.hub.client.HubHealth
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.protocol.PairingLink
import dev.sebastiano.headroom.signin.signInTabIntent
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay

/** The Hub screen with the device around it: the scanner, the permission and the network. */
@Composable
internal fun HubPage(
    controller: HubController?,
    clock: () -> Instant,
    onBack: () -> Unit,
    scanner: HubScanner = rememberPlayScanner(),
) {
    // Without the data layer there is nothing to connect, and no row leads here.
    if (controller == null) return
    val context = LocalContext.current
    val reach = remember(context) { HubReach(context.applicationContext) }
    val hub by controller.state.collectAsStateWithLifecycle()
    var scanProblem by remember { mutableStateOf<HubScanProblem?>(null) }
    // The name waits here while Android asks about the local network.
    var nameToConfirm by rememberSaveable { mutableStateOf("") }
    val askForNetwork =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            // Also after a no: the address can be one that needs no permission.
            controller.confirm(nameToConfirm)
        }
    StayUpToDate(controller)
    val open = { text: String -> openLink(controller, text) }
    HubScreen(
        state =
            HubUiState(
                hub = hub,
                deviceName = remember(reach) { reach.deviceName() },
                obstacle = rememberObstacle(hub, reach),
                scanProblem = scanProblem,
            ),
        actions =
            HubActions(
                onBack = onBack,
                onScan = {
                    scanProblem = null
                    scanner.scan(
                        onText = { if (!open(it)) scanProblem = HubScanProblem.NotALink },
                        onFailure = { scanProblem = HubScanProblem.NoScanner },
                    )
                },
                onLink = open,
                onConfirm = { name ->
                    val permission = reach.missingPermission()
                    if (permission == null) {
                        controller.confirm(name)
                    } else {
                        nameToConfirm = name
                        askForNetwork.launch(permission)
                    }
                },
                onNumber = controller::enter,
                onCancel = controller::cancel,
                onTryAgain = controller::tryAgain,
                onCheck = { controller.check() },
                onLeave = controller::leave,
                onOpenDashboard = { openDashboard(context, it) },
                onOpenAppSettings = { openAppSettings(context) },
            ),
        clock = clock,
    )
}

/** Opens [text] if it is a pairing link, and says whether it is. It contacts nothing yet. */
private fun openLink(controller: HubController, text: String): Boolean {
    val isLink = PairingLink.parse(text) != null
    if (isLink) controller.open(text)
    return isLink
}

@Composable
private fun rememberPlayScanner(): HubScanner {
    val context = LocalContext.current
    return remember(context) { PlayHubScanner(context) }
}

/**
 * The hub can go away, or somebody can remove this device, while the user looks at the page. They
 * may also come back from the dashboard, or from turning the hub on.
 */
@Composable
private fun StayUpToDate(controller: HubController) {
    val owner = LocalLifecycleOwner.current
    LaunchedEffect(controller, owner) {
        owner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            while (true) {
                controller.check(quietly = true)
                delay(pause)
            }
        }
    }
}

private val pause = 15.seconds

/** Looked up again each time that the hub did not answer: the user may have removed it. */
@Composable
private fun rememberObstacle(hub: HubState, reach: HubReach): HubObstacle? {
    val isAway =
        (hub as? HubState.Failed)?.reason == HubFailure.Unreachable ||
            (hub as? HubState.Connected)?.health == HubHealth.Unreachable
    val obstacle by
        produceState<HubObstacle?>(null, hub, reach) {
            value = if (isAway) reach.obstacle() else null
        }
    return obstacle
}

private fun openDashboard(context: Context, address: String) {
    signInTabIntent(context).launchUrl(context, "https://$address/".toUri())
}

private fun openAppSettings(context: Context) {
    context.startActivity(
        Intent(
            Settings.ACTION_APPLICATION_DETAILS_SETTINGS,
            Uri.fromParts("package", context.packageName, null),
        ),
    )
}
