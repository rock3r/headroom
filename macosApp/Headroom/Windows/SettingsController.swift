import AppKit
import HeadroomKit
import SwiftUI

enum SettingsTab: Int, CaseIterable {
    case general, menuBar, accounts, notifications, hub

    var title: String {
        switch self {
        case .general: String(localized: "General")
        case .menuBar: String(localized: "Menu Bar")
        case .accounts: String(localized: "Accounts")
        case .notifications: String(localized: "Notifications")
        case .hub: String(localized: "Hub")
        }
    }

    var symbol: String {
        switch self {
        case .general: "gearshape"
        case .menuBar: "menubar.rectangle"
        case .accounts: "person.2"
        case .notifications: "bell.badge"
        case .hub: "server.rack"
        }
    }
}

/// The Settings window: a toolbar of tabs, as in Apple's own apps.
@MainActor
final class SettingsController {
    private let tabs: SettingsTabs
    private(set) var window: NSWindow?

    init(
        model: AppModel, updates: Updates?, surroundings: Surroundings, addAccount: @escaping () -> Void,
        signIn: @escaping (AccountUi) -> Void
    ) {
        tabs = SettingsTabs(model: model)
        tabs.tabStyle = .toolbar
        tabs.transitionOptions = []
        for tab in SettingsTab.allCases {
            let page = page(tab, model: model, updates: updates, surroundings: surroundings, addAccount: addAccount, signIn: signIn)
            page.title = tab.title
            let item = NSTabViewItem(viewController: page)
            item.identifier = tab.title
            item.label = tab.title
            item.image = NSImage(systemSymbolName: tab.symbol, accessibilityDescription: nil)
            tabs.addTabViewItem(item)
        }
        let window = SettingsWindow(contentViewController: tabs)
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
        _ tab: SettingsTab, model: AppModel, updates: Updates?, surroundings: Surroundings, addAccount: @escaping () -> Void,
        signIn: @escaping (AccountUi) -> Void
    ) -> NSViewController {
        let page = SettingsPage { [weak tabs] in tabs?.contentChanged() }
        let content = Group {
            switch tab {
            case .general: GeneralSettings(loginItem: surroundings.loginItem(), updates: updates)
            case .menuBar: MenuBarSettings()
            case .accounts: AccountsSettings(onAdd: addAccount, onSignIn: signIn)
            case .notifications: NotificationSettings()
            case .hub: HubSettings(updates: updates)
            }
        }
        .frame(width: SettingsTabs.width)
        .fixedSize(horizontal: false, vertical: true)
        .onGeometryChange(for: Double.self) { $0.size.height } action: { [weak page] in page?.height = $0 }
        .frame(maxHeight: .infinity, alignment: .top)
        .modifier(WindowEnvironment())
        .modifier(SurroundingsEnvironment(surroundings: surroundings))
        .environment(model)
        let host = NSHostingController(rootView: content)
        host.sizingOptions = []
        // The page stands under the toolbar already.
        host.safeAreaRegions = []
        page.show(host)
        return page
    }
}

/// Opens with the focus on nothing. macOS would give it to the first control, with a ring around it that
/// the user did not ask for. The first Tab still goes to that control.
private final class SettingsWindow: NSWindow {
    override func orderFrontRegardless() {
        let opens = !isVisible
        super.orderFrontRegardless()
        if opens { makeFirstResponder(nil) }
    }
}

/// Holds a tab's content right under the toolbar and at its full height, whatever height the window
/// has on the way to it. Only the window's bottom edge moves.
private final class SettingsPage: NSViewController {
    private static let tallest = 1_000.0
    private let onResize: () -> Void
    /// Of the content, as SwiftUI measures it.
    var height = 0.0 {
        didSet { if abs(height - oldValue) > 0.5 { onResize() } }
    }

    init(onResize: @escaping () -> Void) {
        self.onResize = onResize
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Headroom has no nibs") }

    override func loadView() {
        view = NSView(frame: CGRect(x: 0, y: 0, width: SettingsTabs.width, height: 0))
        view.clipsToBounds = true
    }

    func show(_ content: NSViewController) {
        addChild(content)
        content.view.translatesAutoresizingMaskIntoConstraints = false
        view.addSubview(content.view)
        NSLayoutConstraint.activate([
            content.view.topAnchor.constraint(equalTo: view.topAnchor),
            content.view.leadingAnchor.constraint(equalTo: view.leadingAnchor),
            content.view.widthAnchor.constraint(equalToConstant: SettingsTabs.width),
            content.view.heightAnchor.constraint(equalToConstant: Self.tallest)
        ])
        // So the height is known before the page first shows.
        view.layoutSubtreeIfNeeded()
    }
}

/// Keeps the window as tall as the tab it shows, with its top edge still.
private final class SettingsTabs: NSTabViewController {
    static let width = 500.0
    private let selection = TabSelection()
    private let model: AppModel

    init(model: AppModel) {
        self.model = model
        super.init(nibName: nil, bundle: nil)
    }

    @available(*, unavailable)
    required init?(coder: NSCoder) { fatalError("Headroom has no nibs") }

    /// AppKit writes the selected tab in the user's accent colour as it is, and yellow on white is no
    /// text to read. So the tabs draw themselves, and look the same otherwise.
    override func toolbar(
        _ toolbar: NSToolbar, itemForItemIdentifier identifier: NSToolbarItem.Identifier, willBeInsertedIntoToolbar flag: Bool
    ) -> NSToolbarItem? {
        let item = super.toolbar(toolbar, itemForItemIdentifier: identifier, willBeInsertedIntoToolbar: flag)
        // The tabs bring their titles along.
        toolbar.displayMode = .iconOnly
        guard let index = tabViewItems.firstIndex(where: { $0.identifier as? String == identifier.rawValue }),
              let tab = SettingsTab(rawValue: index)
        else { return item }
        let button = NSHostingView(rootView: TabButton(tab: tab, selection: selection, model: model) { [weak self] in
            self?.selectedTabViewItemIndex = tab.rawValue
        })
        button.sizingOptions = .intrinsicContentSize
        button.safeAreaRegions = []
        let own = NSToolbarItem(itemIdentifier: identifier)
        own.view = button
        own.isBordered = false
        own.visibilityPriority = .high
        return own
    }

    override func toolbarSelectableItemIdentifiers(_ toolbar: NSToolbar) -> [NSToolbarItem.Identifier] { [] }

    private var shownAt = 0.0

    /// Only now is the toolbar there and its height known.
    override func viewWillAppear() {
        super.viewWillAppear()
        shownAt = CACurrentMediaTime()
        fit(animated: false)
    }

    /// SwiftUI needs a few rounds to measure a page that first shows. That is no change to animate.
    func contentChanged() { fit(animated: CACurrentMediaTime() - shownAt > 0.5) }

    override func tabView(_ tabView: NSTabView, didSelect tabViewItem: NSTabViewItem?) {
        super.tabView(tabView, didSelect: tabViewItem)
        selection.tab = SettingsTab(rawValue: selectedTabViewItemIndex) ?? .general
        fit(animated: true)
    }

    func fit(animated: Bool) {
        guard let window = view.window, tabViewItems.indices.contains(selectedTabViewItemIndex),
              let page = tabViewItems[selectedTabViewItemIndex].viewController as? SettingsPage, page.height >= 1
        else { return }
        var frame = window.frameRect(forContentRect: CGRect(x: 0, y: 0, width: Self.width, height: page.height))
        frame.origin = CGPoint(x: window.frame.minX, y: window.frame.maxY - frame.height)
        // Also when it is on its way to another height: the user may click through the tabs quickly.
        move?.invalidate()
        move = nil
        guard frame != window.frame else { return }
        guard animated, window.isVisible, !Motion.isReduced else {
            window.setFrame(frame, display: true)
            return
        }
        from = window.frame
        to = frame
        start = CACurrentMediaTime()
        // Step by step, and not with `window.animator()`: that gives the content its new height at once
        // and hangs it from the window's bottom edge, so everything in it seems to slide.
        let link = view.displayLink(target: self, selector: #selector(step))
        link.add(to: .main, forMode: .common)
        move = link
    }

    private var move: CADisplayLink?
    private var from = CGRect.zero
    private var to = CGRect.zero
    private var start = 0.0
    private static let duration = 0.2

    @objc private func step(_ link: CADisplayLink) {
        guard let window = view.window else { return link.invalidate() }
        let progress = min((CACurrentMediaTime() - start) / Self.duration, 1)
        let height = (from.height + (to.height - from.height) * (1 - pow(1 - progress, 3))).rounded()
        // From where the window is now: the user may be dragging it.
        window.setFrame(CGRect(x: window.frame.minX, y: window.frame.maxY - height, width: to.width, height: height), display: true)
        if progress == 1 { link.invalidate() }
    }
}

@MainActor
@Observable
final class TabSelection {
    var tab = SettingsTab.general
}

struct TabButton: View {
    let tab: SettingsTab
    let selection: TabSelection
    let model: AppModel
    let action: () -> Void
    @Environment(\.appearsActive) private var appearsActive

    var body: some View {
        let isSelected = selection.tab == tab
        Button(action: action) {
            VStack(spacing: 3) {
                Image(systemName: tab.symbol)
                    .font(.system(size: 19))
                    .frame(height: 24)
                    .modifier(ActionBadge(isShown: needsUser, offset: CGSize(width: 4, height: -1)))
                Text(tab.title)
                    .font(.system(size: 11))
                    .fixedSize()
            }
            .foregroundStyle(isSelected ? AnyShapeStyle(AccentInk(ratio: 4.8)) : AnyShapeStyle(.quietInk))
            .opacity(appearsActive ? 1 : 0.5)
            .padding(.horizontal, 7)
            .padding(.vertical, 5)
            .background(.primary.opacity(isSelected ? 0.07 : 0), in: .rect(cornerRadius: 9, style: .continuous))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
        .accessibilityValue(needsUser ? Text("Action needed") : Text(verbatim: ""))
    }

    private var needsUser: Bool { tab == .hub && model.hubNeedsUser }
}
