import AppKit

/// Starts Headroom. It is an AppKit app that shows SwiftUI views: SwiftUI's own menu bar scene can
/// neither open from a notification nor animate its height with its content.
@main
@MainActor
enum HeadroomApp {
    // NSApplication does not keep its delegate.
    private static let delegate = AppDelegate(mode: LaunchMode(arguments: CommandLine.arguments))

    static func main() {
        WebCache.turnOff()
        WebCache.removeLeftovers()
        let app = NSApplication.shared
        app.delegate = delegate
        app.mainMenu = MainMenu.make()
        app.run()
    }
}
