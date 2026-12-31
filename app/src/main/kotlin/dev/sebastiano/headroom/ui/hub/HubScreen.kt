package dev.sebastiano.headroom.ui.hub

import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.Surface
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.stringResource
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
import dev.sebastiano.headroom.designsystem.HeadroomMotion
import dev.sebastiano.headroom.hub.accounts.HubTasks
import dev.sebastiano.headroom.hub.client.HubMoveUi
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.ui.accounts.StepScaffold
import java.time.ZoneId
import kotlin.time.Clock
import kotlin.time.Instant

const val HUB_TAG: String = "hub"
const val HUB_LINK_FIELD_TAG: String = "hub-link"
const val HUB_NAME_FIELD_TAG: String = "hub-device-name"
const val HUB_NUMBER_FIELD_TAG: String = "hub-number"

/** What the Hub screen shows. */
data class HubUiState(
    val hub: HubState,
    /** What to call this device, until the user types another name. */
    val deviceName: String = "",
    /** What this device lacks to reach the hub, or null. */
    val obstacle: HubObstacle? = null,
    /** The scanner did not open, or the picture was not a pairing link. */
    val scanProblem: HubScanProblem? = null,
    /** The accounts of this device's own, and a move of them to the hub. */
    val move: HubMoveUi? = null,
    /** What the hub needs from the user. */
    val tasks: HubTasks = HubTasks(),
    /** Where the user is, for the dates. */
    val zone: ZoneId = ZoneId.systemDefault(),
)

enum class HubScanProblem {
    NoScanner,
    NotALink,
}

/** Callbacks of the Hub screen. */
data class HubActions(
    val onBack: () -> Unit = {},
    val onScan: () -> Unit = {},
    /** The user pasted or typed this link. Returns false when it is not one. */
    val onLink: (String) -> Boolean = { true },
    val onConfirm: (deviceName: String) -> Unit = {},
    /** The number from the hub's dashboard. */
    val onNumber: (String) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onTryAgain: () -> Unit = {},
    val onCheck: () -> Unit = {},
    val onLeave: () -> Unit = {},
    val onUpdate: () -> Unit = {},
    /** The user has looked at the resets of these accounts. */
    val onResetsAreRight: (accountIds: List<String>) -> Unit = {},
    val onOpenDashboard: (address: String) -> Unit = {},
    val onOpenAppSettings: () -> Unit = {},
    val move: HubMoveActions = HubMoveActions(),
)

/** Connects this device to a hub of the user's own, one step at a time, and shows how it does. */
@Composable
fun HubScreen(
    state: HubUiState,
    actions: HubActions,
    modifier: Modifier = Modifier,
    clock: () -> Instant = Clock.System::now,
) {
    // A hub that needs a new link still counts as connected until the user has one.
    var takesLink by rememberSaveable { mutableStateOf(false) }
    var choosesAccounts by rememberSaveable { mutableStateOf(false) }
    val step =
        when {
            state.move?.isDone == true -> HubStep.Moved
            state.move?.fillsPage == true -> HubStep.Moving
            choosesAccounts && state.move?.canStart == true -> HubStep.ChooseAccounts
            else -> HubStep.of(state.hub, takesLink)
        }
    val effects = HeadroomMotion.effectsSpec<Float>()
    Surface(modifier = modifier.fillMaxSize().testTag(HUB_TAG)) {
        AnimatedContent(
            targetState = step to state,
            contentKey = { it.first },
            transitionSpec = { fadeIn(effects) togetherWith fadeOut(effects) },
            label = "hub step",
        ) { (shownStep, shownState) ->
            StepScaffold(
                title = stringResource(R.string.hub_title),
                navigationIcon = HeadroomIcons.ArrowBack,
                navigationLabel = stringResource(R.string.action_back),
                onNavigate =
                    if (shownStep == HubStep.Moved) actions.move.onDone else actions.onBack,
            ) {
                item {
                    HubStepContent(
                        step = shownStep,
                        state = shownState,
                        actions = actions,
                        clock = clock,
                        onTakeLink = { takesLink = it },
                        onChooseAccounts = { choosesAccounts = it },
                    )
                }
            }
        }
    }
}

/** The page of the Hub screen. The state can change without a change of page. */
internal enum class HubStep {
    Start,
    Confirm,
    Contacting,
    EnterNumber,
    Failed,
    Connected,
    ChooseAccounts,
    Moving,
    Moved,
    Leaving;

    companion object {
        fun of(hub: HubState, takesLink: Boolean): HubStep =
            when (hub) {
                is HubState.NotConnected -> Start
                is HubState.Confirm -> Confirm
                is HubState.Contacting -> Contacting
                is HubState.EnterNumber -> EnterNumber
                is HubState.Failed -> Failed
                is HubState.Connected ->
                    if (takesLink && hub.health.needsNewLink) Start else Connected
                HubState.Leaving -> Leaving
            }
    }
}

@Composable
private fun HubStepContent(
    step: HubStep,
    state: HubUiState,
    actions: HubActions,
    clock: () -> Instant,
    onTakeLink: (Boolean) -> Unit,
    onChooseAccounts: (Boolean) -> Unit,
) {
    val move = state.move
    if (step == HubStep.Moving && move != null) return HubMoveProgress(move, actions.move)
    if (step == HubStep.Moved && move != null) return HubMoveDone(move, actions.move.onDone)
    if (step == HubStep.ChooseAccounts && move != null) {
        return HubMoveChoice(
            move.waiting,
            onMove = {
                onChooseAccounts(false)
                actions.move.onStart(it)
            },
            onClose = { onChooseAccounts(false) },
        )
    }
    HubColumn {
        if (move != null) HubMoveAftermath(move, actions.move)
        HubPairing(step, state, actions, clock, onTakeLink, onChooseAccounts)
    }
}

/** The connection to the hub, or the way to one. */
@Composable
private fun HubPairing(
    step: HubStep,
    state: HubUiState,
    actions: HubActions,
    clock: () -> Instant,
    onTakeLink: (Boolean) -> Unit,
    onChooseAccounts: (Boolean) -> Unit,
) {
    val hub = state.hub
    when {
        step == HubStep.Start -> {
            val canGoBack = hub is HubState.Connected
            HubStart(state, actions, onCancel = { onTakeLink(false) }.takeIf { canGoBack })
        }
        hub is HubState.Confirm -> HubConfirmation(hub, state.deviceName, actions)
        hub is HubState.Contacting -> HubSearch(hub.address, actions)
        hub is HubState.EnterNumber -> HubNumber(hub, actions, clock)
        hub is HubState.Failed -> HubProblem(hub, state.obstacle, actions)
        hub is HubState.Connected ->
            HubConnected(
                hub,
                state,
                actions,
                clock,
                onNewLink = { onTakeLink(true) },
                onMove = { onChooseAccounts(true) },
            )
        else -> HubWaiting(stringResource(R.string.hub_leaving))
    }
}
