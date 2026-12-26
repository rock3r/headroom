import AppKit
import HeadroomKit
import Observation

/// The item in the menu bar. A click opens the panel, and a right click a small menu.
///
/// On macOS 27 it takes part in the menu bar's own tracking: the item stays lit while the panel is
/// open, and the arrow keys move from it to its neighbours. macOS 26 has no API for that, so there
/// the click does the work.
@MainActor
final class StatusItemController: NSObject {
    private let item = NSStatusBar.system.statusItem(withLength: NSStatusItem.variableLength)
    private let model: AppModel
    private let state: PanelState
    private let panel: PanelController
    private let surroundings: Surroundings
    private var shown: StatusContent?
    private var monitor: Any?
    private var clock: Timer?

    init(model: AppModel, state: PanelState, panel: PanelController, surroundings: Surroundings) {
        self.model = model
        self.state = state
        self.panel = panel
        self.surroundings = surroundings
        super.init()
        if let name = surroundings.itemName { item.autosaveName = name }
        item.button?.imagePosition = .imageLeading
        item.button?.font = .monospacedDigitSystemFont(ofSize: 12, weight: .medium)
        panel.onDismiss = { [weak self] in self?.dismiss() }
        if #available(macOS 27, *) {
            item.expandedInterfaceDelegate = self
        } else {
            item.button?.target = self
            item.button?.action = #selector(toggle)
            item.button?.sendAction(on: .leftMouseDown)
        }
        monitor = NSEvent.addLocalMonitorForEvents(matching: [.rightMouseDown, .leftMouseDown]) { [weak self] event in
            MainActor.assumeIsolated { self?.opensMenu(event) == true || self?.togglesPanel(event) == true } ? nil : event
        }
        // The countdown and the "next reset" move on even when no number changes.
        let clock = Timer(timeInterval: 30, repeats: true) { [weak self] _ in
            MainActor.assumeIsolated { self?.draw() }
        }
        clock.tolerance = 5
        RunLoop.main.add(clock, forMode: .common)
        self.clock = clock
        NotificationCenter.default.addObserver(forName: UserDefaults.didChangeNotification, object: surroundings.defaults, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.draw() }
        }
        observe()
    }

    // MARK: Drawing

    /// Redraws whenever the state the content is made of changes.
    private func observe() {
        withObservationTracking { draw() } onChange: { [weak self] in
            Task { @MainActor in self?.observe() }
        }
    }

    private func draw() {
        let style = surroundings.defaults.string(forKey: StatusStyle.key).flatMap(StatusStyle.init) ?? .skyline
        let accountId = surroundings.defaults.string(forKey: StatusStyle.accountKey)
        let content = model.statusContent(style, accountId: accountId, showsLeft: state.showsLeft, projection: state.projection, now: .now)
        let sentence = state.itemSentence(style, accountId: accountId, now: .now)
        item.button?.setAccessibilityLabel(model.isDemo ? "Headroom" : String(localized: "Headroom. \(sentence)"))
        item.button?.toolTip = model.isDemo ? "Headroom" : sentence
        guard content != shown else { return }
        shown = content
        item.button?.image = StatusImage.image(for: content)
        item.button?.title = if case let .account(_, text) = content { text } else { "" }
    }

    // MARK: Opening

    /// Opens the panel from the app itself: a notification, or a link.
    func open() {
        guard !panel.isOpen else { return }
        show(byItself: true)
    }

    /// Whether the menu bar gave the item its place. At launch that takes a moment.
    var hasPlace: Bool { place != nil }

    private var place: (frame: CGRect, screen: NSScreen)? {
        guard let window = item.button?.window, let screen = window.screen,
              PanelPlacement.isInMenuBar(window.frame, screen: screen.frame)
        else { return nil }
        return (window.frame, screen)
    }

    private func show(animated: Bool = true, byItself: Bool = false) {
        if let place {
            panel.open(under: place.frame, on: place.screen, itemWindow: item.button?.window, animated: animated, byItself: byItself)
        } else if let screen = screenWithoutPlace {
            // The item is hidden, as when the menu bar is full. The panel goes where the items are.
            let corner = CGRect(x: screen.visibleFrame.maxX - 40, y: screen.visibleFrame.maxY, width: 24, height: 24)
            panel.open(under: corner, on: screen, itemWindow: item.button?.window, animated: animated, byItself: byItself)
        }
        // Fresh numbers, unless the ones it shows are new.
        if SyncPolicy.shouldRefreshOnOpen(updatedAt: model.updatedAt, now: .now) { model.refresh() }
        if #unavailable(macOS 27) { item.button?.highlight(true) }
    }

    /// The screen the user points at, or the main one when the panel is not there for the user.
    private var screenWithoutPlace: NSScreen? {
        if surroundings.staysInBackground { return NSScreen.screens.first }
        return NSScreen.screens.first { $0.frame.contains(NSEvent.mouseLocation) } ?? .main
    }

    private func dismiss() {
        if #available(macOS 27, *) { item.expandedInterfaceSession?.cancel() }
        hide()
    }

    private func hide(animated: Bool = true) {
        panel.close(animated: animated)
        if #unavailable(macOS 27) { item.button?.highlight(false) }
    }

    @objc private func toggle() {
        if panel.isOpen { hide() } else { show() }
    }

    /// On macOS 26 the button must not follow the mouse, as it clears its highlight when the mouse
    /// goes up. Its action stays, for VoiceOver.
    private func togglesPanel(_ event: NSEvent) -> Bool {
        if #available(macOS 27, *) { return false }
        guard event.type == .leftMouseDown, let window = item.button?.window, event.window === window else { return false }
        toggle()
        return true
    }

    // MARK: The menu

    private func opensMenu(_ event: NSEvent) -> Bool {
        guard let button = item.button, event.window === button.window,
              event.type == .rightMouseDown || event.modifierFlags.contains(.control)
        else { return false }
        if panel.isOpen { dismiss() }
        menu().popUp(positioning: nil, at: CGPoint(x: 0, y: button.bounds.maxY + 6), in: button)
        return true
    }

    private func menu() -> NSMenu {
        let menu = NSMenu()
        menu.addItem(ActionItem(String(localized: "Refresh"), key: "r") { [model] in model.refresh() })
        menu.addItem(.separator())
        menu.addItem(ActionItem(String(localized: "Add Account…"), key: "n") { [state] in state.actions.addAccount() })
        menu.addItem(ActionItem(String(localized: "Settings…"), key: ",") { [state] in state.actions.openSettings() })
        menu.addItem(.separator())
        menu.addItem(ActionItem(String(localized: "Quit Headroom"), key: "q") { NSApp.terminate(nil) })
        return menu
    }
}

@available(macOS 27, *)
extension StatusItemController: @MainActor NSStatusItemExpandedInterfaceDelegate {
    func statusItem(_: NSStatusItem, didBegin _: NSStatusItemExpandedInterfaceSession) {
        // This click is to close it: either the app itself opened it before, without a session, or
        // the click has closed it a moment ago, as one outside the panel.
        guard !panel.isOpen, !panel.wasJustLeft else {
            hide()
            endSession()
            return
        }
        // Opened from the keyboard, the panel is there at once.
        let byKeyboard = NSApp.currentEvent?.type == .keyDown
        show(animated: !byKeyboard)
        // macOS ends a session at a click anywhere else. Without one the panel stays.
        if surroundings.staysInBackground { endSession() }
    }

    func statusItemDidEndExpandedInterfaceSession(_: NSStatusItem, animated: Bool) {
        if !surroundings.staysInBackground { hide(animated: animated) }
    }

    /// Not from inside its own beginning.
    private func endSession() {
        Task { [weak self] in self?.item.expandedInterfaceSession?.cancel() }
    }
}

/// A menu item that runs a closure.
final class ActionItem: NSMenuItem {
    private let run: () -> Void

    init(_ title: String, key: String = "", run: @escaping () -> Void) {
        self.run = run
        super.init(title: title, action: #selector(act), keyEquivalent: key)
        target = self
    }

    @available(*, unavailable)
    required init(coder _: NSCoder) { fatalError("Not made from a nib") }

    @objc private func act() { run() }
}
