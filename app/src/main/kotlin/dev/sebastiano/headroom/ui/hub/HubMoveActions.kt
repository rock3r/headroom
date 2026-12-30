package dev.sebastiano.headroom.ui.hub

/** What the user can do about a move of this device's accounts to the hub. */
data class HubMoveActions(
    val onStart: (accountIds: Set<String>) -> Unit = {},
    val onCancel: () -> Unit = {},
    val onTryAgain: () -> Unit = {},
    val onGiveUp: () -> Unit = {},
    /** The user is sure that the hub of a lost move will never run again. */
    val onHubIsOff: () -> Unit = {},
    /** The user has read what became of the accounts. */
    val onDone: () -> Unit = {},
)
