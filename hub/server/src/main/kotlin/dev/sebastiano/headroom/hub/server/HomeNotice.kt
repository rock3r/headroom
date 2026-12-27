package dev.sebastiano.headroom.hub.server

/** What the hub's first page says once, after the user has done something. */
internal enum class HomeNotice(val key: String, val text: String) {
    Refused("refused", "The device was refused. It cannot use this hub."),
    Removed("removed", "The device was removed. It cannot use this hub any more."),
    NewPassword("new-password", "The password was changed. All other browsers are signed out."),
}
