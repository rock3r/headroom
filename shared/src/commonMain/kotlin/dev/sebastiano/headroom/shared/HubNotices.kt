package dev.sebastiano.headroom.shared

import dev.sebastiano.headroom.hub.protocol.LiveNotice
import dev.sebastiano.headroom.hub.protocol.LiveNoticeKind
import dev.sebastiano.headroom.hub.protocol.LiveNoticeReason
import dev.sebastiano.headroom.hub.protocol.LiveNotices

/** What the hub did with resets that were about to expire, oldest first. */
public data class HubNoticesUi(
    val notices: List<HubNoticeUi>,
    /** The number to ask with the next time. */
    val last: Long,
    /** There were more, which the hub has deleted since. */
    val isIncomplete: Boolean,
)

public data class HubNoticeUi(
    val number: Long,
    val atEpochSeconds: Long,
    /** The reset expired while the hub was still trying. */
    val isLost: Boolean,
    /** In the words of the app, which can do the same by itself. */
    val result: AutoResetUi,
)

internal object HubNoticeMapping {
    fun notices(message: LiveNotices, after: Long): HubNoticesUi =
        HubNoticesUi(
            notices = message.notices.mapNotNull(::notice),
            last = message.notices.maxOfOrNull { it.number } ?: after,
            isIncomplete = message.isIncomplete,
        )

    private fun notice(notice: LiveNotice): HubNoticeUi? {
        val outcome =
            when (notice.kind) {
                LiveNoticeKind.ResetUsed -> "success"
                LiveNoticeKind.ResetMayBeUsed -> "unconfirmed"
                LiveNoticeKind.ResetNotUsed,
                LiveNoticeKind.ResetLost -> outcomeOf(notice.reason)
                // A newer hub says something that this app does not know.
                LiveNoticeKind.Unknown -> return null
            }
        return HubNoticeUi(
            number = notice.number,
            atEpochSeconds = notice.at / MILLIS,
            isLost = notice.kind == LiveNoticeKind.ResetLost,
            result =
                AutoResetUi(
                    key = "hub/${notice.accountId}/${notice.expiresAt / MILLIS}",
                    accountId = notice.accountId,
                    accountName = notice.accountName,
                    outcome = outcome,
                    isTriedAgain = notice.isTriedAgain,
                    expiresAtEpochSeconds = notice.expiresAt / MILLIS,
                    givenBack = notice.givenBack.map { ReturnedUi(it.label, it.percent) },
                ),
        )
    }

    private fun outcomeOf(reason: LiveNoticeReason?): String =
        when (reason) {
            LiveNoticeReason.SignInAgain -> "signInAgain"
            LiveNoticeReason.Blocked -> "blocked"
            LiveNoticeReason.NotSynced -> "notSynced"
            LiveNoticeReason.NotEligible -> "ineligible"
            LiveNoticeReason.NoClock,
            LiveNoticeReason.Unknown,
            null -> "failed"
        }

    private const val MILLIS = 1000
}
