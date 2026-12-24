import Foundation
import HeadroomKit
import Observation
import SwiftUI

/// What the panel is doing: which row is open, which moment it shows, and which numbers it still
/// has to catch up with.
@MainActor
@Observable
final class PanelState {
    /// Where the panel leads: the app's windows, and out of the way.
    struct Actions {
        var close: () -> Void = {}
        var openSettings: () -> Void = {}
        var addAccount: () -> Void = {}
        var signIn: (AccountUi) -> Void = { _ in }
    }

    /// Drives the opening and the closing animation.
    var isShown = false
    /// The horizontal place of the menu bar item over the panel, from 0 to 1.
    var origin = 0.5
    var maxHeight = 700.0
    /// How tall the card is now: beside it a click is not for the panel.
    @ObservationIgnored var cardHeight = 0.0
    /// The rows that show everything. Opening one leaves the others alone, so no row moves away from
    /// under the pointer.
    private(set) var expandedIds: Set<String> = []
    /// The row the arrow keys are on. Only the keyboard sets it, so a mouse never leaves a ring.
    var selectedId: String?
    /// The row to bring into view, for the arrow keys and for a notification.
    private(set) var scrollTarget: String?
    /// The row the pointer rests on. The rail points out its resets.
    var hoveredId: String?
    /// The moment the rail shows, or nil for now.
    private(set) var ahead: Date?
    private(set) var projection: ProjectionUi?
    /// While Option is held, "used" shows as "left", and the other way round.
    var isFlipped = false
    /// The values on screen when the panel last closed. What changes while it is open counts too.
    private(set) var before: [String: Double]?
    /// Off while the bars show `before`, for a moment after the panel opens. The numbers never do.
    private(set) var isCaughtUp = true
    /// How the bars and the rail move next.
    private var motion = Motion.level
    var actions = Actions()

    /// Counts the times the panel opened.
    private(set) var openings = 0
    @ObservationIgnored private var lastSeen: [String: Double] = [:]
    @ObservationIgnored let model: AppModel

    init(model: AppModel) {
        self.model = model
    }

    // MARK: Opening and closing

    /// Puts the bars where they were when the user last looked, so what changed since can move.
    func prepareToOpen(showChanges: Bool = true) {
        let now = Self.levels(model.accounts)
        let changed = now.filter { key, value in lastSeen[key].map { abs($0 - value) >= 1 } ?? false }
        before = showChanges ? now.merging(lastSeen) { _, seen in seen } : nil
        isCaughtUp = changed.isEmpty || !showChanges
        motion = Motion.level
        openings += 1
        model.isPanelOpen = true
        model.continueAfterZCode()
        // A reset whose result came while the panel was closed.
        if let id = model.resetAccountId { expandedIds.insert(id) }
        if let id = model.cursorAccountId { expandedIds.insert(id) }
    }

    /// Lets the bars go to the values of now.
    func reveal() {
        isCaughtUp = true
    }

    func didClose() {
        lastSeen = Self.levels(model.accounts)
        model.isPanelOpen = false
        model.leaveReset()
        model.leaveCursor()
        before = nil
        isCaughtUp = true
        expandedIds = []
        selectedId = nil
        scrollTarget = nil
        hoveredId = nil
        isFlipped = false
        lookAhead(to: nil)
    }

    static func key(_ accountId: String, _ windowId: String) -> String { "\(accountId)/\(windowId)" }

    private static func levels(_ accounts: [AccountUi]) -> [String: Double] {
        var levels: [String: Double] = [:]
        for account in accounts {
            for window in account.windows { levels[key(account.id, window.id)] = window.usedPercent }
            if let primary = account.primary { levels[key(account.id, primary.id)] = primary.usedPercent }
        }
        return levels
    }

    // MARK: What to show

    var showsLeft: Bool { model.showsLeft != isFlipped }

    /// The share used that a window's bar shows: the one of the moment the rail is at, or the one
    /// of now.
    func used(_ window: WindowUi, of account: AccountUi) -> Double {
        projected(window, of: account)?.usedPercent ?? window.usedPercent
    }

    /// Whether the limit is over its pace or nearly used up, at the moment the rail is at.
    func needsAttention(_ window: WindowUi, of account: AccountUi) -> Bool {
        projected(window, of: account)?.needsAttention ?? window.needsAttention
    }

    /// A window's bar, in the terms the user chose: used or left.
    func bar(_ window: WindowUi, of account: AccountUi) -> LevelBar.Value {
        if let projected = projected(window, of: account) {
            return LevelBar.Value(level: shown(projected.usedPercent), ghost: shown(window.usedPercent))
        }
        let before = before?[Self.key(account.id, window.id)].map(shown)
        let now = shown(window.usedPercent)
        return LevelBar.Value(level: isCaughtUp ? now : before ?? now, ghost: before)
    }

    /// The share to show for a share used.
    func shown(_ used: Double) -> Double { showsLeft ? 100 - used : used }

    /// How the bars move: with the pointer while it drags the rail, and gently at any other time.
    func barAnimation(calm: Bool) -> Animation? {
        motion.unless(calm)
    }

    /// The limit's last reset between now and the moment the rail is at.
    func lastReset(_ window: WindowUi, of account: AccountUi) -> Date? {
        (projected(window, of: account)?.lastResetEpochSeconds?.int64Value).map(Date.init(epochSeconds:))
    }

    /// When the limit is back, at the moment the rail is at. `date` is its next reset as of now.
    func resetSentence(_ window: WindowUi, of account: AccountUi, at date: Date, now: Date) -> String {
        if let reset = lastReset(window, of: account) { return String(localized: "Already reset · \(Words.moment(reset, now: now))") }
        // It is past, and the provider has not said so yet.
        if date <= now { return String(localized: "Reset \(Words.moment(date, now: now))") }
        let moment = ahead == nil ? Words.until(date, now: now) : Words.moment(date, now: now)
        return used(window, of: account) >= 100 ? String(localized: "Back \(moment)") : String(localized: "Resets \(moment)")
    }

    /// While the rail is on a reset, the accounts it is for. The others step back.
    var spotlight: Set<String>? {
        guard let ahead else { return nil }
        let accounts = resets(at: ahead).map(\.accountId)
        return accounts.isEmpty ? nil : Set(accounts)
    }

    /// The resets of weekly and longer limits at exactly this moment.
    func resets(at date: Date) -> [RailEventUi] {
        (model.horizon?.events ?? []).filter { !$0.sessionOnly && $0.date == date }
    }

    private func projected(_ window: WindowUi, of account: AccountUi) -> ProjectedWindowUi? {
        projection?.windows.first { $0.accountId == account.id && $0.windowId == window.id }
    }

    func headline(now: Date) -> Words.Headline {
        if let projection { return Words.headline(ahead: projection, now: now) }
        return Words.headline(model.horizon, isDemo: model.isDemo, now: now)
    }

    // MARK: Looking ahead

    /// Returns how many resets the rail passed on the way there, in either direction.
    @discardableResult func lookAhead(to date: Date?) -> Int {
        let crossed = RailLayout.crossed((model.horizon?.events ?? []).map(\.date), from: ahead ?? .now, to: date ?? .now)
        // The bars follow the pointer closely, but a reset is a jump for them, and so is going back.
        motion = date == nil || crossed > 0 ? Motion.release : Motion.track
        ahead = date
        projection = date.map(model.project)
        return crossed
    }

    /// The moment stays, but the numbers it is worked out from are new.
    func numbersChanged() {
        guard let ahead else { return }
        motion = Motion.level
        projection = model.project(ahead)
    }

    // MARK: Rows

    func isExpanded(_ accountId: String) -> Bool { expandedIds.contains(accountId) }

    func toggle(_ accountId: String) {
        if model.resetAccountId == accountId { model.leaveReset() }
        expandedIds.formSymmetricDifference([accountId])
    }

    /// Opens one account, as a notification asks.
    func show(_ accountId: String) {
        guard model.account(id: accountId) != nil else { return }
        expandedIds.insert(accountId)
        scrollTarget = accountId
    }

    func select(forward: Bool) {
        let ids = model.accounts.map(\.id)
        guard !ids.isEmpty else { return }
        defer { scrollTarget = selectedId }
        guard let current = selectedId.flatMap(ids.firstIndex) else {
            selectedId = forward ? ids.first : ids.last
            return
        }
        selectedId = ids[min(max(current + (forward ? 1 : -1), 0), ids.count - 1)]
    }

    func stepRail(forward: Bool) {
        let moments = (model.horizon?.events ?? []).map { Date(epochSeconds: $0.atEpochSeconds) }
        lookAhead(to: RailLayout.step(from: ahead, now: .now, moments: moments, forward: forward))
    }

    /// One step back for Escape. False when there is nothing to go back from.
    func goBack() -> Bool {
        if ahead != nil {
            lookAhead(to: nil)
        } else if !expandedIds.isEmpty {
            expandedIds = []
        } else {
            return false
        }
        return true
    }
}
