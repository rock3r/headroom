package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.data.AccountsRepository
import dev.sebastiano.headroom.model.AlertPreferences
import dev.sebastiano.headroom.model.ResetPolicy
import kotlinx.coroutines.flow.first
import kotlinx.io.IOException

/** Takes accounts out of the app after a move. */
internal class LeavingAccounts(
    private val accounts: AccountsRepository,
    private val alerts: AlertPreferences,
    private val signOut: suspend (accountId: String) -> Unit,
) {
    /**
     * @param newIds the hub's IDs of the accounts that it has now.
     * @return those that are still there, because the app could not delete their sign-ins.
     */
    suspend fun remove(accountIds: List<String>, newIds: Map<String, String>): List<String> {
        keepAlerts(newIds)
        return accountIds.filterNot { signedOut(it) }
    }

    private suspend fun signedOut(accountId: String): Boolean =
        try {
            signOut(accountId)
            true
        } catch (_: IOException) {
            false
        }

    /** Only what the user has changed, as the hub's account can have alerts already. */
    private suspend fun keepAlerts(newIds: Map<String, String>) {
        for (state in accounts.current()) {
            val newId = newIds[state.account.id] ?: continue
            state.snapshot?.windows.orEmpty().filter(ResetPolicy::canAlert).forEach { window ->
                val isOn = alerts.isEnabled(state.account.id, window).first()
                if (isOn != ResetPolicy.alertsByDefault(window)) {
                    alerts.setEnabled(newId, window.id, isOn)
                }
            }
        }
    }
}
