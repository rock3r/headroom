package dev.sebastiano.headroom.ui.resets

import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.ReadOnlyComposable
import androidx.compose.ui.res.stringResource
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.model.Provider
import dev.sebastiano.headroom.model.ResetPool
import dev.sebastiano.headroom.model.ResetPoolStatus
import dev.sebastiano.headroom.model.ResetScope
import dev.sebastiano.headroom.model.WindowKind

/**
 * The words each provider supplies for its resets. The sheet, the detail card and the Resets tab
 * are shared; only these lines change from one provider to another. A pool whose scope is not known
 * gets the neutral line.
 */
internal object ResetCopy {
    /** What a reset from [pool] restores, in one sentence. */
    @Composable
    @ReadOnlyComposable
    fun scope(provider: Provider, pool: ResetPool): String {
        val scope = pool.scope
        if (scope.windowIds.isNotEmpty()) return refills(scope.namedWindowIds)
        val kinds = scope.kinds
        return stringResource(
            when {
                kinds == null -> R.string.reset_scope_unknown
                provider == Provider.Codex && kinds == setOf(WindowKind.Monthly) ->
                    R.string.reset_scope_codex_monthly
                provider == Provider.Codex -> R.string.reset_scope_codex
                provider == Provider.Grok -> R.string.reset_scope_grok
                provider == Provider.ZAi && kinds == setOf(WindowKind.Session) ->
                    R.string.reset_scope_zai_five_hour
                provider == Provider.ZAi -> R.string.reset_scope_zai_week
                else -> R.string.reset_scope_unknown
            },
        )
    }

    /** "Refills your 5-hour session and your weekly limit.", from the window ids a reset clears. */
    @Composable
    @ReadOnlyComposable
    private fun refills(windowIds: List<String>): String {
        val parts = windowIds.map { id -> clears(id) }
        val joined =
            parts.drop(1).fold(parts.first()) { all, next ->
                stringResource(R.string.reset_scope_and, all, next)
            }
        return stringResource(R.string.reset_scope_refills, joined)
    }

    @Composable
    @ReadOnlyComposable
    private fun clears(windowId: String): String =
        when (windowId) {
            "five_hour" -> stringResource(R.string.reset_clears_five_hour)
            "seven_day" -> stringResource(R.string.reset_clears_seven_day)
            "seven_day_opus" -> stringResource(R.string.reset_clears_seven_day_opus)
            "seven_day_sonnet" -> stringResource(R.string.reset_clears_seven_day_sonnet)
            ResetScope.WEEKLY_LIMITS -> stringResource(R.string.reset_clears_weekly_limits)
            else -> clearsOther(windowId)
        }

    /** `weekly_scoped_fable` is "your weekly Fable limit". */
    @Composable
    @ReadOnlyComposable
    private fun clearsOther(windowId: String): String {
        val name = windowId.removePrefix("weekly_scoped_")
        val words = name.replace('_', ' ')
        return if (name == windowId) stringResource(R.string.reset_clears_other, words)
        else
            stringResource(
                R.string.reset_clears_weekly_of,
                words.replaceFirstChar(Char::uppercase),
            )
    }

    /** A provider's own note for the confirmation, or null. Claude's weekly day does not move. */
    @StringRes
    fun confirmNote(provider: Provider): Int? =
        if (provider == Provider.Claude) R.string.reset_note_week_day_stays else null

    /** The label of a pool that cannot be used now, or null when it can. */
    @StringRes
    fun status(status: ResetPoolStatus): Int? =
        when (status) {
            ResetPoolStatus.Ready -> null
            ResetPoolStatus.WaitingForLimit -> R.string.resets_pool_waiting
            ResetPoolStatus.Queued -> R.string.resets_pool_queued
            ResetPoolStatus.Paused -> R.string.resets_pool_paused
            ResetPoolStatus.NotUsableYet -> R.string.resets_pool_not_yet
        }

    /** The service a provider's resets need a separate sign-in to, such as Z.AI's ZCode. */
    fun signInService(provider: Provider): String =
        when (provider) {
            Provider.ZAi -> "ZCode"
            else -> provider.displayName
        }
}
