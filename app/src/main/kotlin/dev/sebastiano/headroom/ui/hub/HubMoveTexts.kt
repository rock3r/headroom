package dev.sebastiano.headroom.ui.hub

import android.icu.text.ListFormatter
import androidx.annotation.StringRes
import androidx.compose.runtime.Composable
import androidx.compose.ui.res.stringResource
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.hub.client.HubMoveProblem
import dev.sebastiano.headroom.hub.client.MovedAccountUi

/** "A, B and C", as the user's language does it. */
internal fun List<String>.asSentence(): String = ListFormatter.getInstance().format(this)

/** Why the accounts are still on this device. */
@Composable
internal fun reasonOf(problem: HubMoveProblem, account: String?): String =
    stringResource(problem.reason, account ?: stringResource(R.string.hub_move_an_account))

/** Some have a place for the name of the account. */
private val HubMoveProblem.reason: Int
    @StringRes
    get() =
        when (this) {
            HubMoveProblem.CouldNotSave -> R.string.hub_move_not_saved
            HubMoveProblem.Changed -> R.string.hub_move_changed
            HubMoveProblem.CouldNotRead -> R.string.hub_move_not_read
            HubMoveProblem.Unreachable -> R.string.hub_move_no_answer
            HubMoveProblem.Incomplete -> R.string.hub_move_incomplete
            HubMoveProblem.Busy -> R.string.hub_move_busy
            HubMoveProblem.SameTwice -> R.string.hub_move_same_twice
            HubMoveProblem.OtherLink -> R.string.hub_move_other_link
            HubMoveProblem.NotForThisHub -> R.string.hub_move_not_for_hub
            HubMoveProblem.TooLate -> R.string.hub_move_too_late
            HubMoveProblem.LostTrack,
            HubMoveProblem.CouldNotRemove -> R.string.hub_move_lost_track
        }

/** Why nobody knows yet who has the accounts. */
internal val HubMoveProblem.waiting: Int
    @StringRes
    get() =
        when (this) {
            HubMoveProblem.Unreachable -> R.string.hub_move_open_no_answer
            HubMoveProblem.Busy -> R.string.hub_move_open_busy
            else -> R.string.hub_move_open_lost_track
        }

/** What is special about an account that the hub has now, or null. */
internal val MovedAccountUi.note: Int?
    @StringRes
    get() =
        when {
            isUnsure -> R.string.hub_moved_unsure
            "cursor" in keptLinks -> R.string.hub_moved_kept_cursor
            keptLinks.isNotEmpty() -> R.string.hub_moved_kept_zcode
            wasOnHub -> R.string.hub_moved_was_there
            else -> null
        }
