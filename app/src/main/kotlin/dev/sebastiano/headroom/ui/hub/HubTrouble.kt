package dev.sebastiano.headroom.ui.hub

import androidx.annotation.StringRes
import dev.sebastiano.headroom.R
import dev.sebastiano.headroom.hub.client.HubFailure
import dev.sebastiano.headroom.hub.client.HubHealth

/** What a button does about a hub that is in trouble. */
internal enum class HubAction(@param:StringRes val label: Int) {
    TryAgain(R.string.hub_try_again),
    UpdateHub(R.string.hub_update),
    NewLink(R.string.hub_new_link),
    OpenDashboard(R.string.hub_open_dashboard),
    OpenAppSettings(R.string.hub_open_app_settings),
    Leave(R.string.hub_leave),
    Forget(R.string.hub_forget),
}

/** Why this device cannot reach a hub, when that is not the hub's fault. */
enum class HubObstacle {
    Offline,

    /** Android asks the user before an app may use the local network, and they said no. */
    NotAllowed,
}

/**
 * Something that went wrong with a hub: what it is, and the one thing that helps most.
 *
 * @property detail can have a place for the version of the hub.
 */
internal data class HubTrouble(
    val tone: Tone,
    @param:StringRes val title: Int,
    @param:StringRes val detail: Int,
    val main: HubAction,
    val quiet: HubAction? = null,
) {
    enum class Tone {
        /** Somebody may be pretending to be the hub. */
        Danger,

        /** Something does not work, and the user can put it right. */
        Caution,

        /** It is over, and nothing is broken. */
        Neutral,
    }
}

/** Why a pairing ended. */
internal fun HubFailure.trouble(obstacle: HubObstacle?): HubTrouble =
    when (this) {
        HubFailure.Unreachable -> unreachable(obstacle, HubAction.NewLink)
        HubFailure.OtherCertificate ->
            danger(R.string.hub_stranger_title, R.string.hub_stranger_link, quiet = null)
        HubFailure.OtherHub ->
            danger(R.string.hub_other_title, R.string.hub_other_link, quiet = null)
        HubFailure.HubTooOld ->
            caution(R.string.hub_too_old_title, R.string.hub_too_old_body, HubAction.NewLink)
        HubFailure.AppTooOld ->
            caution(
                R.string.hub_app_too_old_title,
                R.string.hub_app_too_old_body,
                HubAction.NewLink,
            )
        HubFailure.LinkUnknown ->
            over(R.string.hub_link_unknown_title, R.string.hub_link_unknown_body)
        HubFailure.LinkExpired ->
            over(R.string.hub_link_expired_title, R.string.hub_link_expired_body)
        HubFailure.LinkUsed -> over(R.string.hub_link_used_title, R.string.hub_link_used_body)
        HubFailure.WrongNumber ->
            over(R.string.hub_wrong_number_title, R.string.hub_wrong_number_body)
        HubFailure.Refused -> over(R.string.hub_refused_title, R.string.hub_refused_body)
        HubFailure.TooLate -> over(R.string.hub_too_late_title, R.string.hub_too_late_body)
        HubFailure.CouldNotSave ->
            over(R.string.hub_not_saved_title, R.string.hub_not_saved_body)
                .copy(tone = HubTrouble.Tone.Caution)
    }

/**
 * What is wrong with the hub that this device is connected to, or null.
 *
 * @param canUpdate whether the hub has a newer version ready.
 */
internal fun HubHealth.trouble(obstacle: HubObstacle?, canUpdate: Boolean = false): HubTrouble? =
    when (this) {
        HubHealth.Unknown,
        HubHealth.Fine -> null
        HubHealth.Unreachable -> unreachable(obstacle, HubAction.Leave)
        HubHealth.OtherCertificate ->
            danger(R.string.hub_stranger_title, R.string.hub_stranger_known, HubAction.Leave)
        HubHealth.OtherHub ->
            danger(R.string.hub_other_title, R.string.hub_other_known, HubAction.Leave)
        HubHealth.HubTooOld ->
            if (canUpdate) {
                caution(R.string.hub_too_old_title, R.string.hub_too_old_ready, HubAction.Leave)
                    .copy(main = HubAction.UpdateHub)
            } else {
                caution(R.string.hub_too_old_title, R.string.hub_too_old_body, HubAction.Leave)
            }
        HubHealth.AppTooOld ->
            caution(R.string.hub_app_too_old_title, R.string.hub_app_too_old_body, HubAction.Leave)
        HubHealth.Removed ->
            HubTrouble(
                HubTrouble.Tone.Neutral,
                R.string.hub_removed_title,
                R.string.hub_removed_body,
                HubAction.NewLink,
                HubAction.Forget,
            )
    }

/** Trying again would only ask the same stranger, and its dashboard could be a trap. */
private fun danger(title: Int, detail: Int, quiet: HubAction?) =
    HubTrouble(HubTrouble.Tone.Danger, title, detail, HubAction.NewLink, quiet)

private fun caution(title: Int, detail: Int, quiet: HubAction) =
    HubTrouble(HubTrouble.Tone.Caution, title, detail, HubAction.TryAgain, quiet)

private fun over(title: Int, detail: Int) =
    HubTrouble(
        HubTrouble.Tone.Neutral,
        title,
        detail,
        HubAction.NewLink,
        HubAction.OpenDashboard,
    )

private fun unreachable(obstacle: HubObstacle?, quiet: HubAction): HubTrouble =
    when (obstacle) {
        HubObstacle.Offline -> caution(R.string.hub_offline_title, R.string.hub_offline_body, quiet)
        HubObstacle.NotAllowed ->
            caution(R.string.hub_not_allowed_title, R.string.hub_not_allowed_body, quiet)
                .copy(main = HubAction.OpenAppSettings)
        null -> caution(R.string.hub_unreachable_title, R.string.hub_unreachable_body, quiet)
    }
