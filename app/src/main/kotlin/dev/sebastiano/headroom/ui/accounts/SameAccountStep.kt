package dev.sebastiano.headroom.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.signin.SignInState

/**
 * The provider does not say which account this is, and one subscription must not be on the hub
 * twice. No answer stands out, because a wrong one can cost the user a reset.
 */
@Composable
internal fun SameAccountStep(state: SignInState.SameAccount, actions: AccountsActions) {
    val body =
        if (state.provider.usesApiKey) R.string.signin_same_body_key else R.string.signin_same_body
    Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Text(
            text = stringResource(R.string.signin_same_title),
            style = MaterialTheme.typography.titleMedium,
            modifier = Modifier.semantics { liveRegion = LiveRegionMode.Polite },
        )
        Text(
            text = stringResource(body, state.provider.displayName),
            style = MaterialTheme.typography.bodyLarge,
        )
        Column(
            modifier = Modifier.padding(vertical = 4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            state.accounts.forEach { account ->
                Answer(stringResource(R.string.signin_same_as, account.name)) {
                    actions.onAnswerSameAccount(account.id, true)
                }
            }
            Answer(stringResource(R.string.signin_same_other)) {
                actions.onAnswerSameAccount(null, true)
            }
            Answer(stringResource(R.string.signin_same_unsure)) {
                actions.onAnswerSameAccount(null, false)
            }
        }
        Text(
            text = stringResource(R.string.signin_same_note),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
private fun Answer(text: String, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = Modifier.fillMaxWidth()) {
        Text(text = text, maxLines = 2, overflow = TextOverflow.Ellipsis)
    }
}
