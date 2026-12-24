import AppKit
import HeadroomKit
import SwiftUI

/// Headroom's windows. While one is open Headroom is an ordinary app, with a Dock icon and a menu
/// bar, so the window can be found again. With the last one gone it is only a menu bar item.
@MainActor
final class WindowCoordinator: NSObject {
    private let model: AppModel
    private var settings: SettingsController?
    private var licences: NSWindow?
    private var signIn: SignInWindow?
    /// The app the user came from, to give the focus back to.
    private var previousApp: NSRunningApplication?

    init(model: AppModel) {
        self.model = model
        super.init()
        NotificationCenter.default.addObserver(self, selector: #selector(windowCloses), name: NSWindow.willCloseNotification, object: nil)
        follow { [weak self] in self?.signInMoved() }
    }

    /// The windows of an ordinary app, the About window too. The panel and the menu bar item have
    /// no title bar.
    private var windows: [NSWindow] {
        NSApp.windows.filter { $0.styleMask.contains(.titled) && ($0.isVisible || $0.isMiniaturized) }
    }

    /// Brings a window back that the user put in the Dock. False when there is no window at all.
    func restore() -> Bool {
        let windows = windows
        guard let window = windows.first(where: \.isVisible) ?? windows.first else { return false }
        show(window)
        return true
    }

    // MARK: Settings

    func showSettings(_ tab: SettingsTab? = nil) {
        let controller = settings ?? SettingsController(
            model: model,
            addAccount: { [weak self] in self?.addAccount() },
            signIn: { [weak self] in self?.signIn(to: $0) }
        )
        settings = controller
        if let tab { controller.select(tab) }
        guard let window = controller.window else { return }
        show(window)
    }

    // MARK: Licences

    func showLicences() {
        let window = licences ?? NSWindow(contentViewController: NSHostingController(rootView: LicencesView()))
        if licences == nil {
            window.title = String(localized: "Open-Source Licences")
            window.isReleasedWhenClosed = false
            window.setContentSize(LicencesView.size)
        }
        licences = window
        show(window)
    }

    // MARK: Signing in

    func addAccount() {
        // A sign-in that is under way comes to the front, rather than being thrown away.
        if let signIn, signIn.mode == .add {
            show(signIn.window)
            return
        }
        startSignIn(.add)
    }

    func signIn(to account: AccountUi) {
        let mode = SignInMode.again(accountId: account.id, providerId: account.providerId, title: account.title)
        if let signIn, signIn.mode == mode {
            show(signIn.window)
            return
        }
        startSignIn(mode)
    }

    /// Whether there is a sign-in window to come back to.
    func bringSignInForward() -> Bool {
        guard let signIn else { return false }
        show(signIn.window)
        return true
    }

    private func startSignIn(_ mode: SignInMode) {
        model.headroom.signIn.cancel()
        let window = signIn?.window ?? SignInWindow.makeWindow()
        signIn = SignInWindow(mode: mode, window: window)
        let content = SignInView(mode: mode) { [weak window] in window?.close() }
            .id(mode)
            .modifier(WindowEnvironment())
            .environment(model)
        window.contentViewController = NSHostingController(rootView: content)
        window.title = mode.title
        window.setContentSize(SignInWindow.size)
        show(window)
    }

    /// Back from the browser once the provider answered, without waiting for its "return" link.
    private func signInMoved() {
        let step = model.signInStep
        defer { signIn?.wasInBrowser = step is SignInUiBrowser || step is SignInUiDeviceCode }
        guard let signIn, signIn.wasInBrowser else { return }
        if step is SignInUiFinishing || step is SignInUiSuccess || step is SignInUiFailed { show(signIn.window) }
    }

    // MARK: Showing and closing

    private func show(_ window: NSWindow) {
        if let front = NSWorkspace.shared.frontmostApplication, front != .current { previousApp = front }
        if !window.isVisible, !window.isMiniaturized { window.center() }
        NSApp.setActivationPolicy(.regular)
        if window.isMiniaturized { window.deminiaturize(nil) }
        window.orderFrontRegardless()
        window.makeKeyAndOrderFront(nil)
        // An app that was in the menu bar only can take the focus once its new policy is in force,
        // which is after this turn of the run loop.
        Task {
            NSApp.activate()
            window.makeKeyAndOrderFront(nil)
        }
    }

    @objc private func windowCloses(_ notification: Notification) {
        guard let window = notification.object as? NSWindow, window.styleMask.contains(.titled) else { return }
        if window === signIn?.window {
            signIn = nil
            model.headroom.signIn.cancel()
        }
        // It is still there now. Another window may also open in the same turn, as when Settings
        // leads to a sign-in.
        Task { [weak self] in
            guard let self, windows.isEmpty, NSApp.activationPolicy() == .regular else { return }
            if NSApp.isActive, let previousApp, !previousApp.isTerminated {
                NSApp.yieldActivation(to: previousApp)
                previousApp.activate()
            } else if NSApp.isActive {
                // There is no app to go back to, so macOS picks the next one.
                NSApp.hide(nil)
                NSApp.unhideWithoutActivation()
            }
            previousApp = nil
            NSApp.setActivationPolicy(.accessory)
        }
    }
}

/// The sign-in window, and what it is for.
@MainActor
private struct SignInWindow {
    static let size = CGSize(width: 480, height: 456)

    let mode: SignInMode
    let window: NSWindow
    /// The user was on the provider's page when the step last changed.
    var wasInBrowser = false

    static func makeWindow() -> NSWindow {
        let window = NSWindow(
            contentRect: CGRect(origin: .zero, size: size),
            styleMask: [.titled, .closable, .miniaturizable], backing: .buffered, defer: true
        )
        window.isReleasedWhenClosed = false
        window.collectionBehavior = [.moveToActiveSpace, .fullScreenNone]
        return window
    }
}
