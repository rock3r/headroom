package dev.sebastiano.headroom.model

import kotlin.time.Instant
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.StateFlow

/** A signed-in subscription. One provider can have several accounts. */
public data class Account(
    val id: String,
    val provider: Provider,
    /** What the provider calls the account, for example an email address or a login. */
    val label: String,
    /** The name the user gave the account, or null when they did not name it. */
    val nickname: String? = null,
) {
    /** The name to show: the user's name for the account, or the provider's name. */
    val name: String
        get() = nickname ?: provider.displayName
}

/** The latest known state of one account, as shown in the UI and the widgets. */
public data class AccountState(
    val account: Account,
    val snapshot: QuotaSnapshot?,
    val lastError: QuotaErrorKind? = null,
    val isRefreshing: Boolean = false,
    /** Why an [QuotaErrorKind.Auth] sync failed, when the provider gave a specific reason. */
    val authReason: AuthFailureReason? = null,
    /** False when a hub has the account and does not let this app use its resets. */
    val canUseResets: Boolean = true,
    /**
     * The account is on a hub, which does not know yet what the last attempt to use a reset did.
     */
    val hasUnclearAttempt: Boolean = false,
    /** False when a hub has the account and this app cannot start its ZCode or Cursor sign-in. */
    val canLinkService: Boolean = true,
) {
    /**
     * The weekly window if there is one, otherwise the longest window. The UI leads with it. Never
     * a credit or an unknown window ([QuotaWindow.isInformational]).
     */
    val primaryWindow: QuotaWindow?
        get() {
            val windows =
                snapshot?.windows.orEmpty().filterNot {
                    it.isUnlimited || it.isInformational || isClaudeExtraUsage(it)
                }
            // A window a second sign-in added never leads: the account's own limit does, even when
            // the added one is weekly and the account's is monthly.
            val own = windows.filterNot { it.isSecondary }.ifEmpty { windows }
            return own.firstOrNull { it.kind == WindowKind.Weekly }
                ?: own.firstOrNull { it.kind == WindowKind.Monthly }
                ?: own.maxByOrNull { it.length?.inWholeMilliseconds ?: 0L }
        }

    /**
     * True when the last sync failed because the sign-in expired or was revoked. The user must sign
     * in again. Until then [snapshot] is stale: it is the data of the last sync that worked.
     */
    val isSignInExpired: Boolean
        get() = lastError == QuotaErrorKind.Auth

    /** The session (5-hour and similar) window, when the provider has one. */
    val sessionWindow: QuotaWindow?
        get() =
            snapshot?.windows?.firstOrNull { it.kind == WindowKind.Session && !it.isInformational }

    /**
     * The account's own monthly window when [primaryWindow] is not already monthly, such as
     * OpenCode Go's monthly limit beside its weekly one. Unlimited, informational, secondary, and
     * differently grouped windows are left out, as are separate-allowance providers and Claude's
     * pay-as-you-go extra usage.
     */
    val monthlyWindow: QuotaWindow?
        get() {
            if (
                account.provider == Provider.Claude || account.provider.windowsAreSeparateAllowances
            ) {
                return null
            }
            val primary = primaryWindow ?: return null
            if (primary.kind == WindowKind.Monthly) return null
            return snapshot
                ?.windows
                .orEmpty()
                .filterNot { it.isUnlimited || it.isInformational || it.isSecondary }
                .firstOrNull { it.kind == WindowKind.Monthly && it.group == primary.group }
        }

    /** Claude's pay-as-you-go overage cap never leads or appears as a monthly overview bar. */
    private fun isClaudeExtraUsage(window: QuotaWindow): Boolean =
        account.provider == Provider.Claude && window.id == CLAUDE_EXTRA_USAGE_ID

    /**
     * True when a second Cursor sign-in is linked to this account. Only Grok accounts can link one,
     * and only that sign-in reads their Cursor model pools and Grok Bot pool.
     */
    val cursorLinked: Boolean
        get() = snapshot?.cursorLinked == true

    /** True when a linked Cursor sign-in could not be read in the last sync that worked. */
    val cursorReadFailed: Boolean
        get() = snapshot?.cursorReadFailed == true

    /**
     * The account the user could connect Cursor to: a Grok account with no working Cursor sign-in,
     * or one whose sign-in could not be read. Null for every other account, and for one whose own
     * window already counts its Cursor usage.
     */
    val cursorPrompt: CursorPrompt?
        get() =
            when {
                account.provider != Provider.Grok -> null
                snapshot?.sharesCursorPool == true -> null
                !cursorLinked -> CursorPrompt.NotLinked
                cursorReadFailed -> CursorPrompt.ReadFailed
                else -> null
            }
}

/** What the app asks the user to do about a Grok account's second Cursor sign-in. */
public enum class CursorPrompt {
    /** The account has no Cursor sign-in: the user can connect one to see its Cursor windows. */
    NotLinked,

    /** A Cursor sign-in is linked, but the last sync could not read it: the user can retry. */
    ReadFailed,
}

/**
 * One point of a window's usage history, for the pace chart. [resetsAt] is when the window was due
 * to reset when the point was recorded, or null for points saved before that was stored.
 */
public data class UsagePoint(
    val at: Instant,
    val usedPercent: Double,
    val resetsAt: Instant? = null,
)

/** The single source of quota data for the app and the widgets. */
public interface QuotaRepository {
    public val accounts: StateFlow<List<AccountState>>

    /** Fetches fresh data for one account, or for all accounts when [accountId] is null. */
    public suspend fun refresh(accountId: String? = null)

    public fun history(accountId: String, windowId: String): Flow<List<UsagePoint>>

    /**
     * The committed state, read directly from storage. Use it right after [refresh] when the result
     * must reflect that refresh: [accounts] may publish it a moment later.
     */
    public suspend fun current(): List<AccountState> = accounts.value
}

/** Per-window reset alert switches. */
public interface AlertPreferences {
    public fun isEnabled(accountId: String, window: QuotaWindow): Flow<Boolean>

    public suspend fun setEnabled(accountId: String, windowId: String, enabled: Boolean)
}

/**
 * The next reset the user cares about: the soonest weekly one, else the soonest of any kind.
 * Accounts whose sign-in expired are left out.
 */
public data class NextReset(val account: Account, val window: QuotaWindow) {
    public companion object {
        public fun find(accounts: List<AccountState>, now: Instant): NextReset? {
            // A stale account's reset times are last known, not confirmed: they lead nothing.
            val candidates =
                accounts
                    .filterNot { it.isSignInExpired }
                    .flatMap { state ->
                        state.snapshot?.windows.orEmpty().mapNotNull { window ->
                            val resetsAt = window.resetsAt
                            if (
                                resetsAt != null && resetsAt > now && ResetPolicy.canAlert(window)
                            ) {
                                Candidate(NextReset(state.account, window), resetsAt)
                            } else {
                                null
                            }
                        }
                    }
            val soonestWeekly =
                candidates
                    .filter { it.reset.window.kind == WindowKind.Weekly }
                    .minByOrNull { it.at }
            return (soonestWeekly ?: candidates.minByOrNull { it.at })?.reset
        }

        private data class Candidate(val reset: NextReset, val at: Instant)
    }
}

private const val CLAUDE_EXTRA_USAGE_ID = "extra_usage"
