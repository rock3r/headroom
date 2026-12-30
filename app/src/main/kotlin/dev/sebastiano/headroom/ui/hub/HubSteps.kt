package dev.sebastiano.headroom.ui.hub

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.LoadingIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.designsystem.HeadroomIcons
import dev.sebastiano.headroom.hub.client.HubNotice
import dev.sebastiano.headroom.hub.client.HubState
import dev.sebastiano.headroom.hub.client.NumberProblem
import dev.sebastiano.headroom.hub.protocol.PAIRING_DIGITS
import kotlin.time.Duration.Companion.seconds
import kotlin.time.Instant
import kotlinx.coroutines.delay

/** The parts of a page of the Hub screen, not too wide on a large screen. */
@Composable
internal fun HubColumn(modifier: Modifier = Modifier, content: @Composable () -> Unit) {
    Column(
        modifier = modifier.widthIn(max = 480.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        content()
    }
}

/** One step: what it is, what to do, and the buttons that lead on. */
@Composable
internal fun HubStepColumn(
    title: String,
    detail: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    Column(
        modifier = modifier.widthIn(max = 480.dp).fillMaxWidth(),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            modifier = Modifier.semantics { heading() },
        )
        Text(
            text = detail,
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        content()
    }
}

/** @param onCancel null when there is nothing to go back to. */
@Composable
internal fun HubStart(state: HubUiState, actions: HubActions, onCancel: (() -> Unit)?) {
    val notice = (state.hub as? HubState.NotConnected)?.notice
    // The link has a code that works once: it stays in memory only.
    var link by remember { mutableStateOf("") }
    var isWrong by remember(notice) { mutableStateOf(notice == HubNotice.NotALink) }
    val connect = { isWrong = link.isNotBlank() && !actions.onLink(link) }
    HubStepColumn(
        title = stringResource(R.string.hub_start_title),
        detail = stringResource(R.string.hub_start_body),
    ) {
        if (notice == HubNotice.RemoveInDashboard) {
            HubWarning(stringResource(R.string.hub_remove_in_dashboard))
        }
        Button(onClick = actions.onScan, modifier = Modifier.fillMaxWidth()) {
            Icon(
                painter = painterResource(HeadroomIcons.QrCodeScanner),
                contentDescription = null,
                modifier =
                    Modifier.padding(end = ButtonDefaults.IconSpacing)
                        .size(ButtonDefaults.IconSize),
            )
            Text(stringResource(R.string.hub_scan))
        }
        state.scanProblem?.let { problem ->
            HubWarning(
                stringResource(
                    when (problem) {
                        HubScanProblem.NoScanner -> R.string.hub_scan_failed
                        HubScanProblem.NotALink -> R.string.hub_scan_not_a_link
                    },
                ),
            )
        }
        Text(
            text = stringResource(R.string.hub_paste_heading),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(top = 8.dp),
        )
        OutlinedTextField(
            value = link,
            onValueChange = { text ->
                link = text
                // A whole link leaves nothing to decide. The next step asks before it contacts
                // anything.
                isWrong = false
                if (text.startsWith(LINK_START)) actions.onLink(text)
            },
            label = { Text(stringResource(R.string.hub_link_label)) },
            singleLine = true,
            isError = isWrong,
            supportingText = problemText(R.string.hub_not_a_link.takeIf { isWrong }),
            keyboardOptions =
                KeyboardOptions(
                    autoCorrectEnabled = false,
                    keyboardType = KeyboardType.Uri,
                    imeAction = ImeAction.Go,
                ),
            keyboardActions = KeyboardActions(onGo = { connect() }),
            modifier = Modifier.fillMaxWidth().testTag(HUB_LINK_FIELD_TAG),
        )
        OutlinedButton(onClick = connect, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.hub_continue))
        }
        if (onCancel != null) {
            TextButton(onClick = onCancel, modifier = Modifier.fillMaxWidth()) {
                Text(stringResource(R.string.hub_cancel))
            }
        }
        Text(
            text = stringResource(R.string.hub_what_is_it),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

private const val LINK_START = "headroom://hub?"

@Composable
internal fun HubConfirmation(state: HubState.Confirm, deviceName: String, actions: HubActions) {
    // Null until the user types.
    var typed by rememberSaveable { mutableStateOf<String?>(null) }
    val name = typed ?: deviceName
    HubStepColumn(
        title = stringResource(R.string.hub_confirm_title),
        detail = stringResource(R.string.hub_confirm_body),
    ) {
        Column {
            Text(
                text = stringResource(R.string.hub_address),
                style = MaterialTheme.typography.titleSmall,
            )
            state.addresses.forEach { HubAddressText(it) }
        }
        OutlinedTextField(
            value = name,
            onValueChange = { typed = it },
            label = { Text(stringResource(R.string.hub_device_name)) },
            singleLine = true,
            keyboardOptions = KeyboardOptions(imeAction = ImeAction.Go),
            keyboardActions = KeyboardActions(onGo = { actions.onConfirm(name) }),
            modifier = Modifier.fillMaxWidth().testTag(HUB_NAME_FIELD_TAG),
        )
        Button(onClick = { actions.onConfirm(name) }, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.hub_connect))
        }
        CancelButton(actions)
    }
}

@Composable
internal fun HubSearch(address: String, actions: HubActions) {
    HubStepColumn(
        title = stringResource(R.string.hub_search_title),
        detail = stringResource(R.string.hub_search_body),
    ) {
        HubWaiting(stringResource(R.string.hub_asking_address, address))
        CancelButton(actions)
    }
}

@Composable
internal fun HubNumber(state: HubState.EnterNumber, actions: HubActions, clock: () -> Instant) {
    var digits by rememberSaveable { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    val isComplete = digits.length == PAIRING_DIGITS
    SideEffect(state.isChecking, state.problem) {
        if (state.isChecking) return@SideEffect
        // Without an answer the number can still be right, so it stays.
        val isWrong = state.problem != null && state.problem != NumberProblem.NoAnswer
        if (isWrong) digits = ""
        focus.requestFocus()
    }
    HubStepColumn(
        title = stringResource(R.string.hub_number_title),
        detail = stringResource(R.string.hub_number_body, state.deviceName),
    ) {
        OutlinedTextField(
            value = digits,
            onValueChange = { text ->
                val new = text.filter { it in '0'..'9' }.take(PAIRING_DIGITS)
                val isNew = new != digits
                digits = new
                // The last digit sends the number.
                if (isNew && new.length == PAIRING_DIGITS) actions.onNumber(new)
            },
            label = { Text(stringResource(R.string.hub_number_label)) },
            singleLine = true,
            readOnly = state.isChecking,
            isError = state.problem != null,
            supportingText = problemText(state.problem?.text),
            textStyle =
                MaterialTheme.typography.headlineMedium.copy(fontFamily = FontFamily.Monospace),
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            visualTransformation = TwoGroups,
            modifier = Modifier.fillMaxWidth().focusRequester(focus).testTag(HUB_NUMBER_FIELD_TAG),
        )
        if (state.isChecking) HubWaiting(stringResource(R.string.hub_asking))
        else HubTimeLeft(state.endsAt, clock)
        // Only without an answer must the same number go again.
        if (state.problem == NumberProblem.NoAnswer) {
            Button(
                onClick = { actions.onNumber(digits) },
                enabled = isComplete && !state.isChecking,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(stringResource(R.string.hub_try_again))
            }
        }
        CancelButton(actions)
    }
}

private val NumberProblem.text: Int
    get() =
        when (this) {
            NumberProblem.Wrong -> R.string.hub_number_wrong
            NumberProblem.WrongWithOneTryLeft -> R.string.hub_number_wrong_last
            NumberProblem.NoAnswer -> R.string.hub_number_no_answer
        }

/** How long the hub still waits. The last minute counts in seconds. */
@Composable
private fun HubTimeLeft(endsAt: Long, clock: () -> Instant) {
    val currentClock by rememberUpdatedState(clock)
    var now by remember { mutableLongStateOf(clock().epochSeconds) }
    LaunchedEffect(endsAt) {
        while (now < endsAt) {
            delay(1.seconds)
            now = currentClock().epochSeconds
        }
    }
    val left = (endsAt - now).coerceAtLeast(0).toInt()
    val isShort = left <= SECONDS_IN_A_MINUTE
    val count = if (isShort) left else (left + SECONDS_IN_A_MINUTE - 1) / SECONDS_IN_A_MINUTE
    val text = if (isShort) R.plurals.hub_seconds_left else R.plurals.hub_minutes_left
    val colors = MaterialTheme.colorScheme
    Text(
        text = pluralStringResource(text, count, count),
        style = MaterialTheme.typography.bodyMedium,
        color = if (isShort) colors.error else colors.onSurfaceVariant,
    )
}

private const val SECONDS_IN_A_MINUTE = 60

@Composable
private fun CancelButton(actions: HubActions) {
    TextButton(onClick = actions.onCancel, modifier = Modifier.fillMaxWidth()) {
        Text(stringResource(R.string.hub_cancel))
    }
}

/** The line under a field that says what is wrong, or null. */
private fun problemText(text: Int?): (@Composable () -> Unit)? = text?.let {
    {
        Text(
            text = stringResource(it),
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}

@Composable
internal fun HubAddressText(address: String, modifier: Modifier = Modifier) {
    Text(
        text = address,
        style = MaterialTheme.typography.bodyMedium.copy(fontFamily = FontFamily.Monospace),
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = modifier,
    )
}

@Composable
internal fun HubWarning(text: String, modifier: Modifier = Modifier) {
    Row(
        modifier = modifier.semantics { liveRegion = LiveRegionMode.Polite },
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            painter = painterResource(HeadroomIcons.Error),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.error,
        )
        Text(text = text, style = MaterialTheme.typography.bodyMedium)
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
internal fun HubWaiting(text: String, modifier: Modifier = Modifier) {
    Row(modifier = modifier, verticalAlignment = Alignment.CenterVertically) {
        LoadingIndicator(modifier = Modifier.size(40.dp))
        Text(
            text = text,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier =
                Modifier.padding(start = 8.dp).semantics { liveRegion = LiveRegionMode.Polite },
        )
    }
}
