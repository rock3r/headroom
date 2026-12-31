import AppKit
import HeadroomKit
import Observation

/// The app's state: what HeadroomKit shows, kept up to date by its callbacks, which arrive on the
/// main thread. The Mac twin of the iOS app's model.
@MainActor
@Observable
final class AppModel {
    // Settable, so tests and the state renderer can show any state without a provider.
    var overview: OverviewUi?
    var horizon: HorizonUi?
    var settings: SettingsUi?
    var signInStep: any SignInUi = SignInUiIdle.shared
    var redeemStep: any RedeemUi = RedeemUiIdle.shared
    var zCodeStep: any ServiceSignInUi = ServiceSignInUiIdle.shared
    var cursorStep: any ServiceSignInUi = ServiceSignInUiIdle.shared
    /// Where this Mac stands with a hub.
    var hubState: (any HubState)?
    /// What the hub sends, or nil without a hub. While there is one, the accounts are the hub's.
    var hubLive: HubLiveUi?
    /// Where a move of this Mac's accounts to the hub is.
    var hubMove: HubMoveUi?
    /// The accounts of the last move whose result the user has seen.
    var seenMove: [MovedAccountUi] = []
    /// The resets that automatic use has dealt with on this Mac. A hub must know them too.
    @ObservationIgnored var handledResets: () -> [String] = { [] }
    /// The account that Cursor is being connected to.
    var cursorAccountId: String?
    let providers: [ProviderUi]
    /// The account whose reset Headroom is using by itself right now, since it is about to expire.
    var automaticResetAccountId: String?
    /// When Headroom last used a reset by itself, by account.
    var automaticResets: [String: Date] = [:]
    /// What went wrong the last time it tried, by account.
    var automaticFailures: [String: String] = [:]
    let delights = DelightCenter()
    let resetFlow = ResetFlow()
    @ObservationIgnored var isPanelOpen = false

    @ObservationIgnored let headroom: Headroom
    /// The accounts as they would be at a moment to come. The renderer replaces it.
    @ObservationIgnored var project: (Date) -> ProjectionUi
    @ObservationIgnored private var watches: [Watch] = []

    /// With `live` off nothing arrives from HeadroomKit, and the state stays as it is set.
    init(headroom: Headroom, live: Bool = true) {
        self.headroom = headroom
        providers = headroom.providers
        project = { headroom.horizon.project(atEpochSeconds: Int64($0.timeIntervalSince1970)) }
        guard live else { return }
        watch(headroom.watchOverview) { $0.overview = $1 }
        watch(headroom.horizon.watch) { $0.horizon = $1 }
        watch(headroom.settings.watch) { $0.settings = $1 }
        watch(headroom.signIn.watch) { $0.signInStep = $1 }
        watch(headroom.resets.redeem.watch) {
            let before = $0.redeemStep
            $0.redeemStep = $1
            $0.redeemStepChanged(from: before)
        }
        watch(headroom.resets.automatic.watch) { $0.automaticResetAccountId = $1 }
        watch(headroom.resets.zCode.watch) {
            $0.zCodeStep = $1
            $0.continueAfterZCode()
        }
        watch(headroom.resets.cursor.watch) { $0.cursorStep = $1 }
        watch(headroom.watchDelights) { $0.play($1) }
        watch(headroom.hub.watch) { $0.hubState = $1 }
        watch(headroom.hub.watchLive) { $0.hubLive = $1 }
        watch(headroom.moves.watch) { $0.hubMove = $1 }
    }

    /// Opens Headroom with its database in Application Support and the sign-ins in the Keychain.
    static func live() -> AppModel {
        #if DEBUG
        if SampleRun.isOn { return open(in: SampleRun.folder(), secrets: ForgetfulStore()) }
        #endif
        let support = URL.applicationSupportDirectory.appending(path: "Headroom", directoryHint: .isDirectory)
        return open(in: support, secrets: SignInVault())
    }

    private static func open(in folder: URL, secrets: any SecureValueStore) -> AppModel {
        try? FileManager.default.createDirectory(at: folder, withIntermediateDirectories: true)
        return AppModel(headroom: OpenHeadroomKt.openMacHeadroom(directory: folder.path(percentEncoded: false), secrets: secrets))
    }

    /// Keeps `apply` running on every value `subscribe` delivers, which is on the main thread.
    private func watch<T>(_ subscribe: (@escaping (T) -> Void) -> Watch, apply: @escaping (AppModel, T) -> Void) {
        watches.append(subscribe { [weak self] value in
            MainActor.assumeIsolated {
                if let self { apply(self, value) }
            }
        })
    }

    /// Confetti for a reset, when its switch is on.
    private func play(_ delight: any DelightUi) {
        guard let burst = delight as? DelightUiBurst, settings?.resetConfetti ?? true else { return }
        delights.burst(accountId: burst.accountId, reduced: Motion.isReduced)
    }

    var accounts: [AccountUi] { overview?.accounts ?? [] }

    /// No account is signed in, and the overview shows sample ones.
    var isDemo: Bool { overview?.isDemo ?? false }

    var isRefreshing: Bool { accounts.contains(where: \.isRefreshing) }

    /// When the oldest shown numbers arrived, so "updated 2 min ago" holds for all of them. An
    /// expired sign-in does not count: its row says that it is behind.
    var updatedAt: Date? {
        accounts.filter { !$0.signInExpired }.compactMap { $0.updatedAtEpochSeconds?.int64Value }.min().map(Date.init(epochSeconds:))
    }

    /// Shows how much is left rather than how much is used, as the user chose.
    var showsLeft: Bool { (settings?.quotaDisplay ?? overview?.display) == "left" }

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
        return .health(state.health, hubVersion: state.version, obstacle: nil, canUpdate: false)
    }

    /// A newer version of the hub that the user can install from here.
    var newHubVersion: String? {
        guard isHub, let state = hubState as? HubStateConnected, case let .ready(version) = HubUpdateStage(state) else { return nil }
        return version
    }

    /// Something waits for the user on the page about the hub, so the way there has a badge.
    var hubNeedsUser: Bool {
        HubAttentionKt.hubNeedsUser(state: hubState, move: hubMove, hasResetsToCheck: !uncheckedAccounts.isEmpty)
    }

    /// A hub that nobody can ask may still use this account's resets, so Headroom does not.
    func isHeld(_ account: AccountUi) -> Bool {
        !isHub && hubMove?.lostProviders.contains(account.providerName) == true
    }

    /// The user must look at the resets of this account before the hub uses them by itself.
    func isUnchecked(_ account: AccountUi) -> Bool { hubLive?.uncheckedAccounts.contains(account.id) == true }

    /// The accounts that were moved to the hub, and whose resets the user has not looked at yet.
    var uncheckedAccounts: [AccountUi] { accounts.filter(isUnchecked) }

    /// The user has looked at the resets of these accounts, and only of these.
    func confirmResets(_ accounts: [AccountUi]) { accounts.forEach { headroom.hub.confirmResets(accountId: $0.id) } }

    func provider(id: String) -> ProviderUi? { providers.first { $0.id == id } }

    func account(id: String) -> AccountUi? { accounts.first { $0.id == id } }

    func refresh(accountId: String? = nil) { headroom.refresh(accountId: accountId) }

    /// Syncs every account and returns when it is done.
    func refreshAll() async { try? await headroom.refreshAll() }
}
