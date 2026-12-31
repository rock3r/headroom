import Foundation
import HeadroomKit
import Observation

/// The app's state: what HeadroomKit shows, kept up to date by its callbacks, which arrive on the
/// main thread. The actions forward to HeadroomKit.
@MainActor
@Observable
final class AppModel {
    private(set) var overview: OverviewUi?
    private(set) var settings: SettingsUi?
    private(set) var stats: StatsUi?
    private(set) var resetsTab: ResetsTabUi?
    private(set) var signInStep: any SignInUi = SignInUiIdle.shared
    private(set) var redeemStep: any RedeemUi = RedeemUiIdle.shared
    private(set) var zCodeStep: any ServiceSignInUi = ServiceSignInUiIdle.shared
    private(set) var cursorStep: any ServiceSignInUi = ServiceSignInUiIdle.shared
    /// Where the connection to a hub is, whether or not there is one.
    private(set) var hubState: (any HubState)?
    /// What the hub sends, or nil while the accounts are on this device.
    private(set) var hubLive: HubLiveUi?
    private(set) var hubMove: HubMoveUi?
    /// The end of a move that the user has read about.
    var seenMove: [MovedAccountUi] = []
    let providers: [ProviderUi]
    let delights = DelightCenter()
    /// Where a notification tap asked to go, until the overview goes there.
    var route: Route?

    enum Route: Equatable {
        case overviewTab
        case account(String)
        /// The account's detail, scrolled to its resets, as from a reset reminder.
        case accountResets(String)
        case signIn(accountId: String)
        case resetsTab
        case statsTab
        case hub
    }

    @ObservationIgnored let headroom: Headroom
    @ObservationIgnored private var watches: [Watch] = []

    init(headroom: Headroom) {
        self.headroom = headroom
        providers = headroom.providers
        watch(headroom.watchOverview) { $0.overview = $1 }
        watch(headroom.settings.watch) { $0.settings = $1 }
        watch(headroom.stats.watch) { $0.stats = $1 }
        watch(headroom.resets.watchTab) { $0.resetsTab = $1 }
        watch(headroom.signIn.watch) { $0.signInStep = $1 }
        watch(headroom.resets.redeem.watch) { $0.redeemStep = $1 }
        watch(headroom.resets.zCode.watch) { $0.zCodeStep = $1 }
        watch(headroom.resets.cursor.watch) { $0.cursorStep = $1 }
        watch(headroom.watchDelights) { $0.play($1) }
        watch(headroom.hub.watch) { $0.hubState = $1 }
        watch(headroom.hub.watchLive) { $0.hubLive = $1 }
        watch(headroom.moves.watch) { $0.hubMove = $1 }
    }

    /// Opens Headroom with its database in Application Support and the sign-ins in the Keychain.
    static func live() -> AppModel {
        let support = URL.applicationSupportDirectory.appending(path: "Headroom", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: support, withIntermediateDirectories: true)
        return AppModel(headroom: OpenHeadroomKt.openHeadroom(
            directory: support.path(percentEncoded: false),
            deviceDirectory: deviceDirectory(in: support).path(percentEncoded: false),
            secrets: KeychainStore(),
            onNewIds: { @Sendable ids in MovedAccounts.add(ids) }
        ))
    }

    /// For what is true on this device only. A backup must not bring it back: it could say that the
    /// hub has not got the accounts yet, and then two devices could use the same spare reset.
    static func deviceDirectory(in support: URL) -> URL {
        var directory = support.appending(path: "Device", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        var values = URLResourceValues()
        values.isExcludedFromBackup = true
        try? directory.setResourceValues(values)
        return directory
    }

    /// Keeps `apply` running on every value `subscribe` delivers, which is on the main thread.
    private func watch<T>(_ subscribe: (@escaping (T) -> Void) -> Watch, apply: @escaping (AppModel, T) -> Void) {
        watches.append(subscribe { [weak self] value in
            MainActor.assumeIsolated {
                if let self { apply(self, value) }
            }
        })
    }

    /// Plays a delight HeadroomKit reported, when its switch is on.
    private func play(_ delight: any DelightUi) {
        let reduced = settings?.reduceMotion ?? false
        switch delight {
        case is DelightUiShimmer:
            delights.shimmer(enabled: settings?.refreshShimmer ?? true, reduced: reduced)
        case let burst as DelightUiBurst:
            delights.burst(accountId: burst.accountId, fromNextReset: burst.fromNextReset,
                           providerId: account(id: burst.accountId)?.providerId ?? "",
                           enabled: settings?.resetConfetti ?? true, reduced: reduced)
        default:
            break
        }
    }

    /// "Try" in Settings: plays the shimmer over Settings even while its switch is off, but not with
    /// motion reduced.
    func tryShimmer() {
        delights.previewShimmer(reduced: settings?.reduceMotion ?? false)
    }

    /// "Try" in Settings: confetti from the button, in the first account's colours.
    func tryConfetti() {
        delights.previewBurst(providerId: overview?.accounts.first?.providerId ?? "",
                              reduced: settings?.reduceMotion ?? false)
    }

    func open(_ route: Route) {
        self.route = route
    }

    /// Follows a `headroom://` link from a widget: `account/<id>`, `account/<id>/resets`,
    /// `signin/<id>` or `resets`. A pairing link, `hub?…`, goes to the page that asks before it
    /// contacts the hub.
    func open(_ url: URL) {
        guard url.scheme == "headroom" else { return }
        guard let route = DeepLink.route(url) else { return }
        if route == .hub, url.query() != nil { headroom.hub.open(link: url.absoluteString) }
        open(route)
    }

    func provider(id: String) -> ProviderUi? {
        providers.first { $0.id == id }
    }

    func account(id: String) -> AccountUi? {
        overview?.accounts.first { $0.id == id }
    }

    /// The accounts are on the user's hub, which also syncs them.
    var isHub: Bool { hubLive != nil }

    /// Whether the user signs in to a provider here. A hub can refuse it: then its dashboard does it.
    var signsInHere: Bool { hubLive?.canSignIn ?? true }

    /// Where the user looks after the hub.
    var hubDashboard: URL? {
        isHub ? (hubState as? HubStateConnected)?.dashboard : nil
    }

    /// Why the hub sends nothing, or nil when it does.
    var hubTrouble: HubTrouble? {
        if let trouble = hubMove.flatMap(HubTrouble.move) { return trouble }
        guard isHub, let state = hubState as? HubStateConnected, !state.isBusyUpdating else { return nil }
        return .health(state.health, hubVersion: state.version, obstacle: nil)
    }

    /// Something waits for the user on the page about the hub, so the way there has a badge.
    var hubNeedsUser: Bool {
        HubAttentionKt.hubNeedsUser(state: hubState, move: hubMove, hasResetsToCheck: !uncheckedAccounts.isEmpty)
    }

    /// A hub that nobody can ask may still use this account's resets, so Headroom does not.
    func isHeld(_ account: AccountUi) -> Bool {
        !isHub && hubMove?.lostProviders.contains(account.providerName) == true
    }

    /// The accounts that were moved to the hub, and whose resets the user has not looked at yet.
    var uncheckedAccounts: [AccountUi] {
        (overview?.accounts ?? []).filter { hubLive?.uncheckedAccounts.contains($0.id) == true }
    }

    /// The user has looked at the resets of these accounts, and only of these.
    func confirmResets(_ accounts: [AccountUi]) {
        accounts.forEach { headroom.hub.confirmResets(accountId: $0.id) }
    }

    /// Shows how much is used or how much is left, as the user chose.
    var showsLeft: Bool {
        (settings?.quotaDisplay ?? overview?.display) == "left"
    }

    func refresh(accountId: String? = nil) {
        headroom.refresh(accountId: accountId)
    }

    /// Syncs every account and returns when it is done.
    func refreshAll() async {
        try? await headroom.refreshAll()
    }
}
