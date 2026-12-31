import HeadroomKit
import SwiftUI

/// Every account at a glance, with the next reset on top, as the Android overview.
struct OverviewView: View {
    @Environment(AppModel.self) private var model
    @Namespace private var transitions
    @State private var sheet: Sheet?
    @State private var signingInAgain: AccountUi?
    @State private var path: [AccountLink] = []
    /// On a wide screen the list and the selected account sit side by side, as on Android.
    @State private var selected: AccountLink?
    @Environment(\.horizontalSizeClass) private var sizeClass

    enum Sheet: Identifiable {
        case settings, hub, add, banner, empty
        var id: Self { self }
    }

    var body: some View {
        Group {
            if sizeClass == .regular {
                NavigationSplitView {
                    list(onOpen: { selected = $0 })
                } detail: {
                    NavigationStack {
                        if let selected {
                            AccountDetailView(accountId: selected.accountId, showsResets: selected.showsResets)
                                .id(selected)
                        } else {
                            ContentUnavailableView("Choose an account", systemImage: "sidebar.left")
                        }
                    }
                }
            } else {
                NavigationStack(path: $path) {
                    list(onOpen: nil)
                        .navigationDestination(for: AccountLink.self) { link in
                            AccountDetailView(accountId: link.accountId, showsResets: link.showsResets)
                                .modifier(AccountZoom(link: link, namespace: transitions))
                        }
                }
            }
        }
        .overlayPreferenceValue(DelightAnchors.self) { anchors in
            ConfettiLayer(anchors: anchors)
        }
        .onChange(of: model.route, initial: true) { _, route in
            follow(route)
        }
        .onChange(of: model.overview) {
            follow(model.route)
        }
        .sheet(item: $sheet) { source in
            Group {
                switch source {
                case .settings: SettingsView()
                case .hub: SettingsView(opensHub: true)
                case .add, .banner, .empty: SignInView(mode: .add)
                }
            }
            .modifier(SharedZoom(source: source, namespace: transitions))
        }
        .sheet(item: $signingInAgain) { account in
            SignInView(mode: .again(accountId: account.id, providerId: account.providerId))
        }
    }

    private func list(onOpen: ((AccountLink) -> Void)?) -> some View {
        Group {
            if let overview = model.overview {
                OverviewList(overview: overview, selected: selected?.accountId, onOpen: onOpen,
                             transitions: transitions, onAdd: { sheet = $0 }, onOpenHub: { sheet = .hub }) {
                    signingInAgain = $0
                }
            } else {
                ProgressView()
            }
        }
        .navigationTitle("Headroom")
        .toolbar {
            ToolbarItem(placement: .primaryAction) {
                Button("Add account", systemImage: "plus") { sheet = .add }
                    .matchedTransitionSource(id: Sheet.add, in: transitions)
            }
            if (model.overview?.accounts.count ?? 0) > 1 {
                ToolbarItem(placement: .topBarTrailing) {
                    OverviewSortMenu()
                }
            }
            ToolbarItem(placement: .topBarLeading) {
                Button("Settings", systemImage: "gearshape") { sheet = .settings }
                    .modifier(ActionBadge(isShown: model.hubNeedsUser))
                    .matchedTransitionSource(id: Sheet.settings, in: transitions)
            }
        }
        .refreshable { await model.refreshAll() }
    }

    /// Opens the account, or its sign-in, that a notification tap asked for.
    private func follow(_ route: AppModel.Route?) {
        switch route {
        case .overviewTab:
            path = []
            selected = nil
        case let .account(id):
            open(AccountLink(accountId: id))
        case let .accountResets(id):
            open(AccountLink(accountId: id, showsResets: true))
        case let .signIn(accountId):
            // A tap that launches the app gets here before its accounts load: the route waits for
            // the account to show up in the overview.
            guard let account = model.account(id: accountId) else { return }
            signingInAgain = account
        case .hub:
            sheet = .hub
        case nil, .resetsTab, .statsTab:
            return
        }
        model.route = nil
    }

    private func open(_ link: AccountLink) {
        // Opening the account already on screen would push it again and lose its scroll position.
        if sizeClass == .regular {
            if !link.isShown(by: selected) { selected = link }
        } else if path.count != 1 || !link.isShown(by: path.last) {
            path = [link]
        }
    }
}
