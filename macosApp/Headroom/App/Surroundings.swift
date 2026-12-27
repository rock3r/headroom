import AppKit
import SwiftUI

/// What Headroom may use and change on this Mac, and how much it may get in the user's way. As it
/// is here it is the user's own Headroom.
@MainActor
struct Surroundings {
    var openModel: () -> AppModel = { AppModel.live() }
    var defaults = UserDefaults.standard
    /// The name macOS keeps the menu bar item's place under, if it should keep it.
    var itemName: String? = "Headroom"
    var pasteboard = NSPasteboard.general
    /// What a hub calls this Mac, until the user changes it.
    var macName = Host.current().localizedName ?? "Mac"
    var loginItem: () -> LoginItem = { LoginItem() }
    /// One for all, so the panel and Settings never disagree.
    var notifications = NotificationPermission()
    /// New versions of Headroom, or nil when this build does not look for them.
    var updates: () -> Updates? = { Updates.live() }
    /// Whether links and sign-in pages open in the browser.
    var opensPages = true
    /// Whether Headroom may find out why a hub does not answer.
    var looksAtNetwork = true
    /// Whether Headroom syncs, notifies and uses resets while its panel is closed.
    var runsServices = true
    /// Where Headroom goes by itself when it starts.
    var opensAtLaunch: AppDelegate.Destination?
    /// Headroom never takes the focus, and its panel stays open until someone closes it.
    var staysInBackground = false
    /// Runs once the app is up.
    var atLaunch: () -> Void = {}
}

/// Hands the surroundings on to the views of one window.
struct SurroundingsEnvironment: ViewModifier {
    let surroundings: Surroundings

    func body(content: Content) -> some View {
        content
            .defaultAppStorage(surroundings.defaults)
            .environment(\.pasteboard, surroundings.pasteboard)
            .environment(\.macName, surroundings.macName)
            .environment(\.looksAtNetwork, surroundings.looksAtNetwork)
            .environment(surroundings.notifications)
            .environment(\.openURL, OpenURLAction { [opens = surroundings.opensPages] _ in opens ? .systemAction : .handled })
    }
}

extension EnvironmentValues {
    /// Where Copy puts things.
    @Entry var pasteboard = NSPasteboard.general
    /// The name to suggest for this Mac.
    @Entry var macName = "Mac"
    @Entry var looksAtNetwork = false
}

extension NSPasteboard {
    func copy(_ text: String) {
        clearContents()
        setString(text, forType: .string)
    }
}
