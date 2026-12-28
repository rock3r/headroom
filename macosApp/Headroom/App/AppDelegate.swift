import AppKit
import HeadroomKit

/// Puts the parts of the app together at launch, and sends links, notifications and menu commands
/// to the part they are for.
@MainActor
final class AppDelegate: NSObject, NSApplicationDelegate, NSMenuItemValidation {
    private let mode: LaunchMode
    private var parts: Parts?
    /// Links that opened the app, from before its parts were there.
    private var waiting: [URL] = []

    /// Everything that lives as long as the app.
    private struct Parts {
        let model: AppModel
        let state: PanelState
        let panel: PanelController
        let statusItem: StatusItemController
        let windows: WindowCoordinator
        let services: AppServices?
        let updates: Updates?
        let surroundings: Surroundings
    }

    private static let introducedKey = "introduced"

    init(mode: LaunchMode) {
        self.mode = mode
    }

    /// The unit tests run inside the app, and must not open the user's database or Keychain.
    static var isTestHost: Bool {
        ProcessInfo.processInfo.environment["XCTestConfigurationFilePath"] != nil
    }

    func applicationDidFinishLaunching(_: Notification) {
        guard !Self.isTestHost else { return }
        let surroundings = mode.surroundings
        let model = surroundings.openModel()
        let state = PanelState(model: model)
        let updates = surroundings.updates()
        state.updates = updates
        let panel = PanelController(state: state, model: model, surroundings: surroundings)
        let windows = WindowCoordinator(model: model, updates: updates, surroundings: surroundings)
        let statusItem = StatusItemController(model: model, state: state, panel: panel, surroundings: surroundings)
        let services = surroundings.runsServices ? AppServices(model: model, permission: surroundings.notifications) { [weak self] in self?.go(to: $0) } : nil
        parts = Parts(
            model: model, state: state, panel: panel, statusItem: statusItem, windows: windows, services: services,
            updates: updates, surroundings: surroundings
        )

        state.actions = PanelState.Actions(
            close: { [weak panel] in panel?.onDismiss() },
            openSettings: { [weak self] in self?.openSettings() },
            addAccount: { [weak self] in self?.addAccount() },
            signIn: { [weak self] in self?.signIn(to: $0) },
            openHub: { [weak self] in self?.go(to: .hub(link: nil)) }
        )
        if surroundings.staysInBackground {
            // A reviewer may have no way to click the menu bar item.
            windows.onLastClose = { [weak statusItem] in statusItem?.open() }
        }
        services?.start()
        Task { [permission = surroundings.notifications] in await permission.update() }
        follow { [weak model] in Self.apply(theme: model?.settings?.theme) }
        introduce()
        surroundings.atLaunch()
        if let destination = surroundings.opensAtLaunch { go(to: destination) }

        let links = waiting
        waiting = []
        links.forEach(open)
    }

    // MARK: Where things lead

    /// Where a notification or a link goes.
    enum Destination: Equatable {
        case panel
        case account(String)
        /// The confirmation of a reset. A notification leads here, but no link does.
        case offeredReset(accountId: String)
        case signIn(accountId: String)
        /// Back from the provider's page: the sign-in window, or the panel for a reset's sign-in.
        case signedIn
        /// The Hub page. With a pairing link it asks there before Headroom contacts anything.
        case hub(link: String?)

        /// Follows `headroom://signed-in`, `headroom://account/<id>`, `headroom://signin/<id>` and
        /// the pairing link of a hub, `headroom://hub?…`.
        init?(_ url: URL) {
            guard url.scheme == "headroom" else { return nil }
            let id = url.pathComponents.dropFirst().first
            switch (url.host(), id) {
            case ("signed-in", _): self = .signedIn
            case let ("account", id?): self = .account(id)
            case let ("signin", id?): self = .signIn(accountId: id)
            case ("hub", _) where SettingsTab.shown.contains(.hub): self = .hub(link: url.absoluteString)
            default: self = .panel
            }
        }
    }

    private var going: Task<Void, Never>?

    /// Goes there now, or in a moment when the link or the notification launched the app: the
    /// accounts then still have to load, and the menu bar item has no place yet.
    private func go(to destination: Destination) {
        // Opening the app again must not take a waiting notification's place.
        if case .panel = destination, going != nil { return }
        going?.cancel()
        going = nil
        guard !isReady else {
            arrive(at: destination)
            return
        }
        going = Task { [weak self] in
            for _ in 0 ..< 30 where self?.isReady == false {
                try? await Task.sleep(for: .milliseconds(100))
                if Task.isCancelled { return }
            }
            self?.going = nil
            self?.arrive(at: destination)
        }
    }

    /// The item gets its place soon after launch, or never when the menu bar hides it.
    private var isReady: Bool {
        guard let parts, parts.model.overview != nil else { return false }
        return parts.statusItem.hasPlace || launched.duration(to: .now) > .seconds(2)
    }

    private let launched = ContinuousClock.now

    private func arrive(at destination: Destination) {
        guard let parts else { return }
        switch destination {
        case .panel:
            parts.statusItem.open()
        case let .account(id):
            parts.statusItem.open()
            parts.state.show(id)
        case let .offeredReset(id):
            parts.statusItem.open()
            parts.state.show(id)
            Task { [model = parts.model] in await model.startOfferedReset(accountId: id) }
        case let .signIn(id):
            if let account = parts.model.account(id: id) { signIn(to: account) }
        case let .hub(link):
            closePanel()
            if let link { parts.model.headroom.hub.open(link: link) }
            parts.windows.showSettings(.hub)
        case .signedIn:
            if !parts.windows.bringSignInForward() { parts.statusItem.open() }
        }
    }

    @objc func refresh() { parts?.model.refresh() }

    @objc func openSettings() {
        closePanel()
        parts?.windows.showSettings()
    }

    @objc func openLicences() { parts?.windows.showLicences() }

    @objc func checkForUpdates() { parts?.updates?.check() }

    @objc func addAccount() {
        closePanel()
        parts?.windows.addAccount()
    }

    private func signIn(to account: AccountUi) {
        closePanel()
        parts?.windows.signIn(to: account)
    }

    private func closePanel() {
        guard let panel = parts?.panel, panel.isOpen else { return }
        panel.onDismiss()
    }

    // MARK: The system's requests

    func validateMenuItem(_ item: NSMenuItem) -> Bool {
        switch item.action {
        case #selector(checkForUpdates): parts?.updates != nil
        case #selector(refresh): parts?.model.isDemo == false && parts?.model.isRefreshing == false
        default: true
        }
    }

    func application(_: NSApplication, open urls: [URL]) {
        guard parts != nil else {
            waiting += urls
            return
        }
        urls.forEach(open)
    }

    private func open(_ url: URL) {
        if let destination = Destination(url) { go(to: destination) }
    }

    /// Opening Headroom again from Finder or Spotlight: a menu bar app has no window to show, so
    /// it shows its panel.
    func applicationShouldHandleReopen(_: NSApplication, hasVisibleWindows: Bool) -> Bool {
        if parts?.windows.restore() != true { go(to: .panel) }
        return false
    }

    func applicationSupportsSecureRestorableState(_: NSApplication) -> Bool { true }

    // MARK: Launch

    /// Opens the panel by itself the first time, so nobody has to look for a new icon.
    private func introduce() {
        guard let model = parts?.model, let defaults = parts?.surroundings.defaults, !defaults.bool(forKey: Self.introducedKey) else { return }
        follow { [weak self, weak model] in
            guard let overview = model?.overview, !defaults.bool(forKey: Self.introducedKey) else { return }
            defaults.set(true, forKey: Self.introducedKey)
            guard overview.isDemo else { return }
            self?.go(to: .panel)
        }
    }

    private static func apply(theme: String?) {
        let appearance: NSAppearance? = switch theme {
        case "light": NSAppearance(named: .aqua)
        case "dark": NSAppearance(named: .darkAqua)
        default: nil
        }
        if NSApp.appearance != appearance { NSApp.appearance = appearance }
    }
}
