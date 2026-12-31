package dev.sebastiano.headroom.hub.client

/**
 * Whether the user has to do something on the app's page about the hub. The way to that page then
 * has a badge.
 *
 * A hub that does not answer is not enough: often it answers again by itself, for example when the
 * user comes home. A hub that updates itself needs nothing either.
 *
 * @param hasResetsToCheck whether accounts were moved to the hub, and nobody has looked at their
 *   resets yet.
 */
public fun hubNeedsUser(state: HubState?, move: HubMoveUi?, hasResetsToCheck: Boolean): Boolean =
    hasResetsToCheck || move.needsUser || (state as? HubState.Connected).needsUser

private val HubMoveUi?.needsUser: Boolean
    get() =
        this != null &&
            (canStart && waiting.isNotEmpty() || problem != null || lostProviders.isNotEmpty())

private val HubState.Connected?.needsUser: Boolean
    get() =
        when (this?.health) {
            null,
            HubHealth.Unknown,
            HubHealth.Fine,
            HubHealth.Unreachable -> false
            HubHealth.HubTooOld -> update?.state?.isInProgress != true
            HubHealth.OtherCertificate,
            HubHealth.OtherHub,
            HubHealth.AppTooOld,
            HubHealth.Removed -> true
        }
