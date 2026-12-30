package dev.sebastiano.headroom.hub.server

/** What the hub's first page says once, after the user has done something. */
internal enum class HomeNotice(val key: String, val text: String) {
    Refused("refused", "The device was refused. It cannot use this hub."),
    Removed("removed", "The device was removed. It cannot use this hub any more."),
    ReadOnly("read-only", "The device is read-only now. It cannot change anything."),
    NotReadOnly("not-read-only", "The device can now make changes."),
    AccountAdded("account-added", "The account was added."),
    SignedInAgain("signed-in", "The new sign-in was saved."),
    AccountRemoved("account-removed", "The account was removed, with its history and sign-in."),
    ResetsChecked(
        "resets-checked",
        "Thank you. The hub knows now that the spare resets are right.",
    ),
    SettingsSaved("settings-saved", "The settings were saved."),
    NewPassword("new-password", "The password was changed. All other browsers are signed out."),
}
