package dev.sebastiano.headroom.hub.client

public enum class HubMoveStep {
    None,
    /** The accounts are still this app's. */
    Sending,
    /** Only the hub knows whose the accounts are. */
    Asking,
    /** The accounts are not this app's any more, and it removes them. */
    Removing,
}

/**
 * Where a move is.
 *
 * @property waiting the accounts of this app that nobody syncs while there is a hub.
 * @property problem why the last move ended without a result, or what is in the way of this one.
 * @property problemAccount the name of the account with the [problem], if it is about one.
 * @property moved the accounts of the last move, since the app started.
 * @property moving the accounts that are on their way, until the move is over.
 * @property lostProviders the providers whose resets this app does not use, because a hub that
 *   nobody can ask may still use them.
 */
public data class HubMoveUi(
    val step: HubMoveStep,
    val canStart: Boolean,
    val waiting: List<WaitingAccountUi>,
    val problem: HubMoveProblem?,
    val problemAccount: String?,
    val moved: List<MovedAccountUi>,
    val lostProviders: List<String>,
    val moving: List<MovingAccountUi> = emptyList(),
) {
    val canCancel: Boolean
        get() = step == HubMoveStep.Sending

    /** The hub does not say how the move ended. */
    val canGiveUp: Boolean
        get() = step == HubMoveStep.Asking && problem != null

    /** The hub has the accounts, and the user should see how it went. */
    val isDone: Boolean
        get() = step == HubMoveStep.None && moved.isNotEmpty()

    /** The hub had them all before, so the move only took them away from this app. */
    val hadHubAll: Boolean
        get() = moved.isNotEmpty() && moved.all { it.wasOnHub }

    /** From the first step to the result, there is nothing else to do with the hub. */
    val fillsPage: Boolean
        get() =
            when (step) {
                HubMoveStep.Sending,
                HubMoveStep.Asking -> true
                HubMoveStep.Removing -> problem == null
                HubMoveStep.None -> isDone
            }

    /** Nothing here is new to the hub, so the user has nothing to choose. */
    val isAllOnHub: Boolean
        get() = waiting.isNotEmpty() && waiting.all { it.isOnHub }

    /** Some of them are new to the hub, and it has the others already. */
    val isMixed: Boolean
        get() = !isAllOnHub && waiting.any { it.isOnHub }
}

/**
 * @property isOnHub the hub has this subscription already. A move then only gives it the history,
 *   and removes the account from this app. False also when nobody knows.
 */
public data class WaitingAccountUi(
    val id: String,
    val providerId: String,
    val name: String,
    val isOnHub: Boolean,
)

/** An account that is on its way to the hub. */
public data class MovingAccountUi(val providerId: String, val name: String)

/**
 * @property hubId the account's ID on the hub.
 * @property wasOnHub the hub had it already, and has kept its own sign-in.
 * @property isUnsure the hub does not know if it has it twice, and uses no resets for it.
 * @property keptLinks `zcode` or `cursor`, where the hub had another sign-in and has kept it.
 */
public data class MovedAccountUi(
    val providerId: String,
    val name: String,
    val hubId: String?,
    val wasOnHub: Boolean,
    val isUnsure: Boolean,
    val keptLinks: List<String>,
)

/** What went wrong with a move. */
public enum class HubMoveProblem {
    /** This app could not save where the move is. */
    CouldNotSave,
    /** An account came or went after the user chose. */
    Changed,
    /** This app could not read all of an account, for example because the Keychain is locked. */
    CouldNotRead,
    /** The hub did not answer. */
    Unreachable,
    /** Not all of it arrived. */
    Incomplete,
    /** The hub uses a reset of one of the accounts right now. */
    Busy,
    /** Two of the accounts are the same subscription. */
    SameTwice,
    /** An attempt to use a reset is still open, and needs a ZCode sign-in that the hub has not. */
    OtherLink,
    /** The hub does not know this kind of account. */
    NotForThisHub,
    /** The hub waited too long, and has deleted what it got. */
    TooLate,
    /** The hub answers, but it does not say what became of the move. */
    LostTrack,
    /** The accounts are on the hub, but this app could not remove its own sign-ins. */
    CouldNotRemove,
}
