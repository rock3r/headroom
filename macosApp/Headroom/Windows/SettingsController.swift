import AppKit
import HeadroomKit
import SwiftUI

enum SettingsTab: Int, CaseIterable {
    case general, menuBar, accounts, notifications

    var title: String {
        switch self {
        case .general: String(localized: "General")
        case .menuBar: String(localized: "Menu Bar")
        case .accounts: String(localized: "Accounts")
        case .notifications: String(localized: "Notifications")
        }
    }

    var symbol: String {
        switch self {
        case .general: "gearshape"
        case .menuBar: "menubar.rectangle"
        case .accounts: "person.2"
        case .notifications: "bell.badge"
        }
    }
}

/// The Settings window: a toolbar of tabs, as in Apple's own apps.
@MainActor
final class SettingsController {
    private let tabs = SettingsTabs()
    private(set) var window: NSWindow?

    init(model: AppModel, addAccount: @escaping () -> Void, signIn: @escaping (AccountUi) -> Void) {
        tabs.tabStyle = .toolbar
        for tab in SettingsTab.allCases {
            let page = page(tab, model: model, addAccount: addAccount, signIn: signIn)
            page.title = tab.title
            let item = NSTabViewItem(viewController: page)
            item.label = tab.title
            item.image = NSImage(systemSymbolName: tab.symbol, accessibilityDescription: nil)
            tabs.addTabViewItem(item)
        }
        let window = NSWindow(contentViewController: tabs)
        window.styleMask = [.titled, .closable, .miniaturizable]
        window.toolbarStyle = .preference
        window.isReleasedWhenClosed = false
        window.collectionBehavior = [.moveToActiveSpace, .fullScreenNone]
        self.window = window
        tabs.fit(animated: false)
    }

    func select(_ tab: SettingsTab) {
        tabs.selectedTabViewItemIndex = tab.rawValue
    }

    private func page(
        _ tab: SettingsTab, model: AppModel, addAccount: @escaping () -> Void, signIn: @escaping (AccountUi) -> Void
    ) -> NSViewController {
        let content = Group {
            switch tab {
            case .general: GeneralSettings()
            case .menuBar: MenuBarSettings()
            case .accounts: AccountsSettings(onAdd: addAccount, onSignIn: signIn)
            case .notifications: NotificationSettings()
            }
        }
        .frame(width: SettingsTabs.width)
        .modifier(WindowEnvironment())
        .environment(model)
        let host = NSHostingController(rootView: content)
        host.sizingOptions = .preferredContentSize
        return host
    }
}

/// Keeps the window as tall as the tab it shows, with its top edge still.
private final class SettingsTabs: NSTabViewController {
    static let width = 500.0

    override func tabView(_ tabView: NSTabView, didSelect tabViewItem: NSTabViewItem?) {
        super.tabView(tabView, didSelect: tabViewItem)
        fit(animated: view.window?.isVisible == true)
    }

    override func preferredContentSizeDidChange(for viewController: NSViewController) {
        super.preferredContentSizeDidChange(for: viewController)
        fit(animated: view.window?.isVisible == true)
    }

    func fit(animated: Bool) {
        guard let window = view.window, tabViewItems.indices.contains(selectedTabViewItemIndex),
              let page = tabViewItems[selectedTabViewItemIndex].viewController
        else { return }
        var size = page.preferredContentSize
        if size.height < 1 { size = page.view.fittingSize }
        guard size.height >= 1 else { return }
        size.width = Self.width
        var frame = window.frameRect(forContentRect: CGRect(origin: .zero, size: size))
        frame.origin = CGPoint(x: window.frame.minX, y: window.frame.maxY - frame.height)
        guard frame != window.frame else { return }
        guard animated, !NSWorkspace.shared.accessibilityDisplayShouldReduceMotion else {
            window.setFrame(frame, display: true)
            return
        }
        NSAnimationContext.runAnimationGroup { context in
            context.duration = 0.2
            context.timingFunction = CAMediaTimingFunction(controlPoints: 0.23, 1, 0.32, 1)
            window.animator().setFrame(frame, display: true)
        }
    }
}
