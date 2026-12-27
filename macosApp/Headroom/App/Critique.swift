#if DEBUG
import AppKit
import HeadroomKit
import UserNotifications

/// Headroom for a design critique. The demo accounts are signed in, so every control is there and
/// does what it says, but nothing leaves the app: no request, page, notification or login item, and
/// none of the user's data, preferences or clipboard. Every launch starts from the same state.
/// There is one exception: it can pair with a hub that runs on this Mac.
@MainActor
enum Critique {
    static func surroundings(hubMoment: String? = nil) -> Surroundings {
        // Without its folder it must not fall back to anything that belongs to the user.
        guard let folder = try? newFolder(),
              let defaults = UserDefaults(suiteName: folder.appending(path: "preferences").path(percentEncoded: false))
        else { fatalError("Critique mode has no temporary folder") }
        return Surroundings(
            openModel: {
                AppModel(headroom: OpenSampleHeadroomKt.openSampleHeadroom(
                    directory: folder.path(percentEncoded: false), secrets: ForgetfulStore(), hubMoment: hubMoment
                ))
            },
            defaults: defaults,
            itemName: nil,
            pasteboard: .withUniqueName(),
            macName: "Studio",
            loginItem: { LoginItem(service: .pretend()) },
            notifications: NotificationPermission(.pretend()),
            updates: { Updates(updater: PretendUpdater()) },
            opensPages: false,
            looksAtNetwork: false,
            runsServices: false,
            opensAtLaunch: hubMoment == nil ? .panel : .hub(link: nil),
            staysInBackground: true,
            atLaunch: { BackgroundFocus.shared.start() }
        )
    }

    static func newFolder() throws -> URL {
        let folder = FileManager.default.temporaryDirectory
            .appending(path: "headroom-critique-\(UUID().uuidString)", directoryHint: .isDirectory)
        try FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return folder
    }
}

/// Lets Headroom's front window look and act as if the user were in it, without taking the keyboard
/// from the app the user is really in. macOS sends keys to the key window and draws it as active, and
/// Headroom has no key window here. Only the window is told: macOS leaves the focus where it is.
@MainActor
final class BackgroundFocus {
    static let shared = BackgroundFocus()
    private var monitor: Any?
    private weak var focused: NSWindow?
    /// An open menu takes the keys by itself.
    private var openMenus = 0

    func start() {
        guard monitor == nil else { return }
        monitor = NSEvent.addLocalMonitorForEvents(matching: [.keyDown, .keyUp]) { [weak self] event in
            MainActor.assumeIsolated { self?.deliver(event) ?? false } ? nil : event
        }
        // Every update of a window follows a turn of the run loop, so also the ones that open and close.
        NotificationCenter.default.addObserver(forName: NSWindow.didUpdateNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.follow() }
        }
        for (name, change) in [(NSMenu.didBeginTrackingNotification, 1), (NSMenu.didEndTrackingNotification, -1)] {
            NotificationCenter.default.addObserver(forName: name, object: nil, queue: nil) { [weak self] _ in
                MainActor.assumeIsolated { self?.openMenus += change }
            }
        }
    }

    private func deliver(_ event: NSEvent) -> Bool {
        follow()
        guard openMenus == 0, NSApp.keyWindow == nil, let window = focused else { return false }
        // AppKit moves the focus only in the active app.
        if event.keyCode == PanelWindow.tab, event.type == .keyDown {
            if let panel = window as? PanelWindow, panel.onTab() { return true }
            if event.modifierFlags.contains(.shift) { window.selectPreviousKeyView(nil) } else { window.selectNextKeyView(nil) }
        } else {
            window.sendEvent(event)
        }
        return true
    }

    private func follow() {
        guard NSApp.keyWindow == nil else { return }
        let front = Self.frontWindow
        guard front !== focused else { return }
        focused?.resignKey()
        focused?.resignMain()
        focused = front
        front?.becomeKey()
        if front?.canBecomeMain == true { front?.becomeMain() }
    }

    private static var frontWindow: NSWindow? {
        let numbers = NSWindow.windowNumbers(options: []) ?? []
        let windows = numbers.compactMap { NSApp.window(withWindowNumber: $0.intValue) }
        return windows.first { $0.canBecomeKey && ($0 is PanelWindow || $0.styleMask.contains(.titled) || $0.isSheet) }
    }
}

private extension LoginItem.Service {
    static func pretend() -> Self {
        var isOn = false
        return Self(status: { isOn ? .on : .off }, set: { isOn = $0 }, openSettings: {})
    }
}

/// Always has the newest version.
@MainActor
private final class PretendUpdater: Updater {
    var onEvent: (UpdateEvent) -> Void = { _ in }
    private(set) var lastChecked: Date?
    var checksByItself = true
    var installsByItself = false

    func check() {
        lastChecked = .now
        onEvent(.checked)
    }
}

private extension NotificationAccess {
    /// Not asked yet, and allowed once asked.
    static func pretend() -> Self {
        var status = UNAuthorizationStatus.notDetermined
        return Self(status: { status }, request: { status = .authorized }, openSettings: {})
    }
}
#endif
