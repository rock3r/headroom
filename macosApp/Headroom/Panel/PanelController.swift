import AppKit
import SwiftUI

/// The window under the menu bar item. It never activates Headroom, so the app the user is in keeps
/// its focus.
///
/// The window is a clear sheet, and the card hangs from its top. While the card moves, the sheet is as
/// tall as the screen allows. The card can then grow and shrink with its content, in one animation,
/// while the window stays still. At rest the sheet is only as tall as the card, so a picture of the
/// window has nothing below it. Clicks beside the card go to the app below, since macOS passes them
/// through clear pixels.
@MainActor
final class PanelController {
    static let cardWidth = 344.0
    /// Room around the card for its shadow.
    static let bleed = 36.0

    private let state: PanelState
    private let model: AppModel
    private let surroundings: Surroundings
    let window: PanelWindow
    private let host: NSView
    private weak var itemWindow: NSWindow?
    /// The window at its tallest.
    private var sheet = CGRect.zero
    private var settling: Task<Void, Never>?
    private var staysUntil = ContinuousClock.now
    private var leftAt: ContinuousClock.Instant?
    private var monitors: [Any] = []
    private var observers: [NSObjectProtocol] = []
    private var closing: Task<Void, Never>?
    private var revealing: Task<Void, Never>?
    /// Called when the user leaves the panel, so the menu bar item can end its session.
    var onDismiss: () -> Void = {}

    init(state: PanelState, model: AppModel, surroundings: Surroundings = Surroundings()) {
        self.state = state
        self.model = model
        self.surroundings = surroundings
        window = PanelWindow()
        let host = NSHostingView(
            rootView: PanelRoot().modifier(SurroundingsEnvironment(surroundings: surroundings)).environment(state).environment(model)
        )
        host.sizingOptions = []
        // The card's view is always as tall as the sheet, and a shorter window cuts it off below the
        // card. If the view changed its height too, SwiftUI would animate the whole card's place.
        host.autoresizingMask = .minYMargin
        let content = NSView()
        content.addSubview(host)
        window.contentView = content
        self.host = host
        window.onKey = { [weak self] in self?.perform($0) ?? false }
        window.onTab = { [state] in state.showsFirstFocus() }
        window.onPointer = { [state] in state.usesPointer() }
        state.onCardResize = { [weak self] in self?.cardResized() }
    }

    var isOpen: Bool { window.isVisible && closing == nil }

    /// `itemWindow` is the menu bar item's own: a click there is for the item to handle. `animated`
    /// is off for the keyboard, where any animation is a wait. `byItself` is for a panel that the
    /// user did not open: at launch, and after a click on a notification, macOS still moves the
    /// focus around, and that must not close it.
    func open(under anchor: CGRect, on screen: NSScreen, itemWindow: NSWindow?, animated: Bool = true, byItself: Bool = false) {
        self.itemWindow = itemWindow
        staysUntil = byItself ? .now + .seconds(1.5) : .now
        closing?.cancel()
        closing = nil
        revealing?.cancel()
        place(under: anchor, on: screen)
        state.prepareToOpen(showChanges: animated)
        flip(with: NSEvent.modifierFlags)
        window.orderFrontRegardless()
        settle()
        if !surroundings.staysInBackground { window.makeKey() }
        watchForLeaving()
        // The user can have changed it in System Settings since.
        Task { [permission = surroundings.notifications] in await permission.update() }
        // SwiftUI drops the animation, and leaves the card invisible, when it comes in one update
        // with what else changes at an opening. So that goes first.
        window.contentView?.layoutSubtreeIfNeeded()
        if animated {
            withAnimation(calm ? Motion.swap : Motion.panelOpen) { state.isShown = true }
        } else {
            state.isShown = true
        }
        // Long enough to see where the bars were, before they move.
        revealing = Task { [state] in
            try? await Task.sleep(for: .milliseconds(420))
            if !Task.isCancelled { state.reveal() }
        }
    }

    func close(animated: Bool = true) {
        guard isOpen else { return }
        stopWatching()
        guard animated else {
            finishClosing()
            return
        }
        withAnimation(Motion.panelClose) { state.isShown = false }
        closing = Task {
            try? await Task.sleep(for: Motion.panelCloseDuration)
            guard !Task.isCancelled else { return }
            finishClosing()
        }
    }

    private func finishClosing() {
        closing = nil
        revealing?.cancel()
        settling?.cancel()
        state.isShown = false
        window.orderOut(nil)
        state.didClose()
    }

    private func place(under anchor: CGRect, on screen: NSScreen) {
        let visible = screen.visibleFrame
        let maxHeight = PanelPlacement.maxHeight(anchor: anchor, visible: visible)
        let card = PanelPlacement.card(size: CGSize(width: Self.cardWidth, height: maxHeight), anchor: anchor, visible: visible)
        state.maxHeight = maxHeight
        state.origin = PanelPlacement.origin(card: card, anchor: anchor)
        sheet = card.insetBy(dx: -Self.bleed, dy: 0).divided(atDistance: 0, from: .minYEdge).remainder
            .union(card.offsetBy(dx: 0, dy: -Self.bleed))
        window.setFrame(sheet, display: true)
        host.frame = CGRect(origin: .zero, size: sheet.size)
    }

    private func cardResized() {
        guard isOpen else { return }
        if state.cardHeight + Self.bleed > window.frame.height { window.setFrame(sheet, display: false) }
        settle()
    }

    /// Fits the window to its card once the card has been still for a while.
    private func settle() {
        settling?.cancel()
        // A reviewer's film shows only the place that the window had when the film began.
        guard !surroundings.staysInBackground else { return }
        settling = Task { [weak self] in
            try? await Task.sleep(for: .milliseconds(500))
            guard !Task.isCancelled, let self, isOpen, state.cardHeight > 0 else { return }
            window.setFrame(PanelPlacement.fitted(sheet, to: state.cardHeight + Self.bleed), display: false)
        }
    }

    private var calm: Bool { Motion.isReduced }

    // MARK: Leaving

    private func watchForLeaving() {
        guard monitors.isEmpty else { return }
        if let monitor = NSEvent.addLocalMonitorForEvents(matching: .flagsChanged, handler: { [weak self] event in
            MainActor.assumeIsolated { self?.flip(with: event.modifierFlags) }
            return event
        }) { monitors.append(monitor) }
        // What the user does elsewhere is not about this panel then.
        guard !surroundings.staysInBackground else { return }
        let clicks: NSEvent.EventTypeMask = [.leftMouseDown, .rightMouseDown, .otherMouseDown]
        if let monitor = NSEvent.addGlobalMonitorForEvents(matching: clicks, handler: { [weak self] _ in
            MainActor.assumeIsolated { self?.leave() }
        }) { monitors.append(monitor) }
        // The global monitor does not see clicks in Headroom's own windows.
        if let monitor = NSEvent.addLocalMonitorForEvents(matching: clicks, handler: { [weak self] event in
            MainActor.assumeIsolated { self?.clicked(event) ?? false } ? nil : event
        }) { monitors.append(monitor) }
        let workspace = NSWorkspace.shared.notificationCenter
        for name in [NSWorkspace.activeSpaceDidChangeNotification, NSWorkspace.didActivateApplicationNotification] {
            observers.append(workspace.addObserver(forName: name, object: nil, queue: .main) { [weak self] note in
                let app = note.userInfo?[NSWorkspace.applicationUserInfoKey] as? NSRunningApplication
                let isUs = app?.processIdentifier == ProcessInfo.processInfo.processIdentifier
                MainActor.assumeIsolated { if !isUs { self?.lostFocus() } }
            })
        }
        let center = NotificationCenter.default
        observers.append(center.addObserver(forName: NSApplication.didChangeScreenParametersNotification, object: nil, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated { self?.onDismiss() }
        })
        // Something else has the keyboard now, such as Spotlight, which is no app that activates.
        // Without it, Escape would not close the panel, and nobody says when Option is let go.
        observers.append(center.addObserver(forName: NSWindow.didResignKeyNotification, object: window, queue: .main) { [weak self] _ in
            MainActor.assumeIsolated {
                self?.flip(with: [])
                self?.lostFocus()
            }
        })
    }

    /// True right after a click elsewhere, or a loss of focus, closed the panel. On macOS 27 a click
    /// on the menu bar item does both, as the menu bar is another process, and only then reaches
    /// the item.
    var wasJustLeft: Bool {
        leftAt.map { ContinuousClock.now - $0 < .milliseconds(300) } ?? false
    }

    private func leave() {
        leftAt = .now
        onDismiss()
    }

    private func lostFocus() {
        guard ContinuousClock.now < staysUntil else {
            leave()
            return
        }
        // It stays, so it needs the keyboard back: Escape has to work.
        Task { [weak self, staysUntil] in
            try? await Task.sleep(until: staysUntil)
            guard let self, isOpen, !window.isKeyWindow else { return }
            window.makeKey()
        }
    }

    private func stopWatching() {
        monitors.forEach(NSEvent.removeMonitor)
        monitors = []
        for observer in observers {
            NSWorkspace.shared.notificationCenter.removeObserver(observer)
            NotificationCenter.default.removeObserver(observer)
        }
        observers = []
    }

    /// Closes the panel for a click beside the card. True when the click was in the panel's window,
    /// on the shadow, and so has nowhere else to go.
    private func clicked(_ event: NSEvent) -> Bool {
        guard event.window === window else {
            if event.window !== itemWindow { onDismiss() }
            return false
        }
        let card = CGRect(x: Self.bleed, y: window.frame.height - state.cardHeight, width: Self.cardWidth, height: state.cardHeight)
        guard state.cardHeight > 0, !card.contains(event.locationInWindow) else { return false }
        onDismiss()
        return true
    }

    private func flip(with modifiers: NSEvent.ModifierFlags) {
        state.isFlipped = modifiers.intersection([.command, .option, .control, .shift]) == .option
    }

    private func perform(_ key: PanelKey) -> Bool {
        switch key {
        case .back:
            let wentBack = model.isUsingReset ? model.stepBackInReset() : state.goBack()
            // A reset that is on its way, or needs an answer, is there when the panel opens again.
            if !wentBack { onDismiss() }
        case .nextRow, .previousRow:
            state.usesKeyboard()
            state.focusRow(forward: key == .nextRow)
        case .activate:
            // At once, as any animation is a wait for the keyboard. No other control leaves Space or
            // Return to the panel but a button Return, which the window handles.
            guard state.showsFocus, case let .account(id) = state.focus else { return false }
            state.toggle(id)
        case .later: state.stepRail(forward: true)
        case .sooner: state.stepRail(forward: false)
        case .nextReset, .previousReset:
            // Option is part of the key here, and no wish to see the other numbers.
            state.isFlipped = false
            state.stepReset(forward: key == .nextReset)
        case .refresh: model.refresh()
        case .copy:
            guard let account = state.rowId.flatMap(model.account(id:)) else { return false }
            surroundings.pasteboard.copy(state.sentence(account))
        case .settings: state.actions.openSettings()
        case .addAccount: state.actions.addAccount()
        case .quit: NSApp.terminate(nil)
        case .close: onDismiss()
        }
        return true
    }
}

/// A borderless panel that takes key presses without making Headroom the active app.
final class PanelWindow: NSPanel {
    init() {
        super.init(contentRect: .zero, styleMask: [.borderless, .nonactivatingPanel], backing: .buffered, defer: true)
        isOpaque = false
        backgroundColor = .clear
        hasShadow = false
        level = .popUpMenu
        hidesOnDeactivate = false
        isMovable = false
        animationBehavior = .none
        collectionBehavior = [.canJoinAllSpaces, .fullScreenAuxiliary, .transient, .ignoresCycle]
        title = "Headroom"
        setAccessibilitySubrole(.systemDialog)
    }

    /// Takes a key that no control in the panel wanted, and says whether it had a use for it.
    var onKey: (PanelKey) -> Bool = { _ in false }
    /// Takes the Tab key first. True when that is all there is to do.
    var onTab: () -> Bool = { false }
    var onPointer: () -> Void = {}

    override var canBecomeKey: Bool { true }

    override func sendEvent(_ event: NSEvent) {
        switch event.type {
        case .keyDown where event.keyCode == Self.tab:
            if onTab() { return }
        case .leftMouseDown, .rightMouseDown:
            onPointer()
        default:
            break
        }
        super.sendEvent(event)
    }

    override func keyDown(with event: NSEvent) {
        if handle(event) { return }
        // macOS presses the button that has the focus with Space alone. In the panel Return does too.
        if [36, 76].contains(event.keyCode), !event.isARepeat, let space = Self.space(like: event) {
            sendEvent(space.down)
            sendEvent(space.up)
            return
        }
        super.keyDown(with: event)
    }

    static let tab: UInt16 = 48

    private static func space(like event: NSEvent) -> (down: NSEvent, up: NSEvent)? {
        func make(_ type: NSEvent.EventType) -> NSEvent? {
            .keyEvent(with: type, location: .zero, modifierFlags: [], timestamp: event.timestamp, windowNumber: event.windowNumber,
                      context: nil, characters: " ", charactersIgnoringModifiers: " ", isARepeat: false, keyCode: 49)
        }
        guard let down = make(.keyDown), let up = make(.keyUp) else { return nil }
        return (down, up)
    }

    override func performKeyEquivalent(with event: NSEvent) -> Bool {
        event.modifierFlags.contains(.command) && handle(event) || super.performKeyEquivalent(with: event)
    }

    private func handle(_ event: NSEvent) -> Bool {
        PanelKey(keyCode: event.keyCode, characters: event.charactersIgnoringModifiers, modifiers: event.modifierFlags).map(onKey) ?? false
    }
}
