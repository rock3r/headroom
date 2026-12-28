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
        var openHub: () -> Void = {}
    }

    /// Drives the opening and the closing animation.
    var isShown = false
    /// The horizontal place of the menu bar item over the panel, from 0 to 1.
    var origin = 0.5
    var maxHeight = 700.0
    /// How tall the card is now: beside it a click is not for the panel.
    @ObservationIgnored var cardHeight = 0.0 {
        didSet { if cardHeight != oldValue { onCardResize() } }
    }
    @ObservationIgnored var onCardResize: () -> Void = {}
    /// The row that shows everything. Opening another closes it, so every account stays in sight.
    private(set) var expandedId: String?
    /// What has the keyboard's focus, when the panel's own views have to know.
    enum Focus: Hashable {
        case account(String)
        case rail
    }

    /// The panel's views keep it equal to the system's focus.
    var focus: Focus?
    /// Whether the user moves around with the keyboard. A pointer needs no ring.
    private(set) var showsFocus = false
    /// The row the user was at last, by pointer or by keyboard. The arrow keys go on from there.
    private(set) var rowId: String?
    /// The row to bring into view, for the arrow keys and for a notification.
    private(set) var scrollTarget: String?
    /// The row the pointer rests on. The rail points out its resets.
    var hoveredId: String?
    /// The moment the rail shows, or nil for now.
    private(set) var ahead: Date?
    private(set) var projection: ProjectionUi?
    var isDraggingRail = false
    /// While Option is held, "used" shows as "left", and the other way round.
    var isFlipped = false
    /// The values on screen when the panel last closed. What changes while it is open counts too.
    private(set) var before: [String: Double]?
    /// Off while the bars show `before`, for a moment after the panel opens. The numbers never do.
    private(set) var isCaughtUp = true
    /// How the bars and the rail move next.
    private var motion = Motion.level
    var actions = Actions()
    /// New versions of Headroom, when this build looks for them.
    var updates: Updates?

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
        if let id = model.resetAccountId { expandedId = id }
    }

    /// Lets the bars go to the values of now.
    func reveal() {
        isCaughtUp = true
    }

    func didClose() {
        lastSeen = Self.levels(model.accounts)
        model.isPanelOpen = false
        model.leaveReset()
        before = nil
        isCaughtUp = true
        expandedId = nil
        focus = nil
        showsFocus = false
        rowId = nil
        scrollTarget = nil
        isDraggingRail = false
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

    /// A limit at the moment the panel shows: the one the rail is at, or now.
    private func shape(_ window: WindowUi, of account: AccountUi) -> ProjectedWindowUi? {
        (projection?.windows ?? model.horizon?.windows)?.first { $0.accountId == account.id && $0.windowId == window.id }
    }

    /// The share used that a window's bar shows.
    func used(_ window: WindowUi, of account: AccountUi) -> Double {
        projected(window, of: account)?.usedPercent ?? window.usedPercent
    }

    /// The one test for a limit in trouble, for everything that turns red: it is used up, or it runs
    /// out before its reset.
    func isInTrouble(_ window: WindowUi, of account: AccountUi) -> Bool {
        shape(window, of: account)?.isInTrouble ?? (window.usedPercent >= 100 && !window.isUnlimited && !window.isInformational)
    }

    /// Where an even pace would be, in percent used.
    func evenPace(_ window: WindowUi, of account: AccountUi) -> Double? {
        let pace = ahead == nil ? window.expectedPercent?.doubleValue : projected(window, of: account)?.expectedPercent?.doubleValue
        return pace.flatMap { $0 > 0 && $0 < 100 ? $0 : nil }
    }

    /// A session that has ended by the moment the rail is at. When the next one starts, and how much
    /// it uses, nobody knows, so there is nothing to show for it.
    func isOver(_ window: WindowUi, of account: AccountUi) -> Bool {
        guard ahead != nil, window.kind == "session" else { return false }
        return window.resetsAtEpochSeconds == nil || lastReset(window, of: account) != nil
    }

    /// A window's bar, in the terms the user chose: used or left.
    func bar(_ window: WindowUi, of account: AccountUi) -> LevelBar.Value {
        if let projected = projected(window, of: account) { return LevelBar.Value(level: shown(projected.usedPercent)) }
        let before = before?[Self.key(account.id, window.id)].map(shown)
        let now = shown(window.usedPercent)
        return LevelBar.Value(level: isCaughtUp ? now : before ?? now, ghost: before)
    }

    /// Where a limit is heading from the moment the panel shows, or nil when it is too early to say.
    func forecast(_ window: WindowUi, of account: AccountUi, now: Date) -> String? {
        let shape = shape(window, of: account)
        let reset = ahead == nil ? window.resetsAtEpochSeconds?.int64Value : shape?.nextResetEpochSeconds?.int64Value
        guard let reset, let expected = evenPace(window, of: account) else { return nil }
        return Words.forecast(
            used: used(window, of: account), expected: expected, runsOutAt: shape?.runsOutAtEpochSeconds.map { Date(epochSeconds: $0.int64Value) },
            resetsAt: Date(epochSeconds: reset), showsLeft: showsLeft, from: ahead ?? now, now: now
        )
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
        if let reset = lastReset(window, of: account) { return String(localized: "Reset \(Words.moment(reset, now: now))") }
        // It is past, and the provider has not said so yet.
        if date <= now { return String(localized: "Reset \(Words.moment(date, now: now))") }
        let moment = ahead == nil ? Words.until(date, now: now) : Words.moment(date, now: now)
        return used(window, of: account) >= 100 ? String(localized: "Back \(moment)") : String(localized: "Resets \(moment)")
    }

    /// Whether the rail is on a reset of this account.
    func isAtReset(of accountId: String) -> Bool {
        ahead.map { resets(at: $0).contains { $0.accountId == accountId } } ?? false
    }

    /// The resets of weekly and longer limits at exactly this moment.
    func resets(at date: Date) -> [RailEventUi] {
        (model.horizon?.events ?? []).filter { !$0.sessionOnly && $0.date == date }
    }

    private func projected(_ window: WindowUi, of account: AccountUi) -> ProjectedWindowUi? {
        projection?.windows.first { $0.accountId == account.id && $0.windowId == window.id }
    }

    func headline(now: Date) -> Words.Headline {
        if let projection, let horizon = model.horizon { return Words.headline(ahead: projection, outages: horizon.outages, now: now) }
        if let hub = model.hubLive, model.accounts.isEmpty { return Words.headline(ofEmptyHub: hub) }
        return Words.headline(model.horizon, isDemo: model.isDemo, spareResets: spareResets, now: now)
    }

    /// The resets that the headline's account has to spare.
    private var spareResets: Int32 {
        guard !model.isDemo, let id = model.horizon?.outlook.accountId else { return 0 }
        return model.account(id: id)?.resets?.availableNow ?? 0
    }

    /// What the timeline says to VoiceOver: "Now", "Today 20:00", or "Saturday 08:15, Grok resets".
    func spokenMoment(now: Date) -> String {
        guard let ahead else { return String(localized: "Now") }
        let events = (model.horizon?.events ?? []).filter { $0.date == ahead }.map {
            $0.sessionOnly ? String(localized: "\($0.accountTitle) session resets") : String(localized: "\($0.accountTitle) resets")
        }
        return ([Words.spokenMoment(ahead, now: now)] + events).joined(separator: ", ")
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

    /// The moment stays, but the numbers it is worked out from are new. A moment that is past by now
    /// is no look ahead any more.
    func numbersChanged() {
        guard let ahead else { return }
        guard ahead > .now else {
            lookAhead(to: nil)
            return
        }
        motion = Motion.level
        projection = model.project(ahead)
    }

    // MARK: Rows

    /// What VoiceOver says of an account's row: what the row shows now, in order.
    func words(_ account: AccountUi, now: Date = .now) -> String {
        if account.signInExpired { return String(localized: "Sign in again to update") }
        guard let window = account.primary else {
            return account.balance.map { Formats.balance($0.amount, unit: $0.unit) } ?? String(localized: "No numbers yet")
        }
        if window.isUnlimited { return String(localized: "No limit") }
        var parts = [amount(window, of: account)]
        if let end = shape(window, of: account)?.runsOutAtEpochSeconds?.int64Value {
            parts.append(String(localized: "at its limit \(Words.around(Date(epochSeconds: end), now: now))"))
        }
        if let reset = window.resetsAtEpochSeconds?.int64Value {
            parts.append(resetSentence(window, of: account, at: Date(epochSeconds: reset), now: now).sentenceContinued)
        }
        if let second = account.second, !isOver(second, of: account) {
            let amount = amount(second, of: account)
            parts.append(second.kind == "session" ? String(localized: "session \(amount)") : String(localized: "monthly \(amount)"))
        }
        if let count = account.resets?.availableNow, count > 0 { parts.append(Words.spareResets(count)) }
        return parts.joined(separator: ", ")
    }

    /// "38% left" or "62% used".
    func amount(_ window: WindowUi, of account: AccountUi) -> String {
        let value = Words.percent(shown(used(window, of: account)))
        return showsLeft ? String(localized: "\(value) left") : String(localized: "\(value) used")
    }

    /// What Copy takes: "Claude: 38% left, resets Mon 08:19".
    func sentence(_ account: AccountUi) -> String { "\(account.title): \(words(account))" }

    /// What the menu bar item says to VoiceOver and in its tooltip: the headline, after the account that
    /// the user picked for the item, as the headline can be about another one.
    func itemSentence(_ style: StatusStyle, accountId: String?, now: Date) -> String {
        let headline = headline(now: now).sentence
        guard style == .account, let account = model.menuBarAccount(accountId) else { return headline }
        return "\(account.title): \(words(account, now: now)). \(headline)"
    }

    func isExpanded(_ accountId: String) -> Bool { expandedId == accountId }

    /// Opens a row, and closes the one that was open, or closes this one.
    func toggle(_ accountId: String) {
        if let expandedId, model.resetAccountId == expandedId { model.leaveReset() }
        expandedId = expandedId == accountId ? nil : accountId
        rowId = accountId
    }

    /// Opens one account, as a notification asks.
    func show(_ accountId: String) {
        guard model.account(id: accountId) != nil else { return }
        if !isExpanded(accountId) { toggle(accountId) }
        scrollTarget = accountId
    }

    // MARK: Keyboard and pointer

    func usesKeyboard() { showsFocus = true }

    func usesPointer() { if showsFocus { showsFocus = false } }

    /// The first Tab only shows where the focus is, when it is on a row that the user has not been at.
    func showsFirstFocus() -> Bool {
        let isFirst = !showsFocus && rowId == nil && focus != nil
        showsFocus = true
        if isFirst, case let .account(id) = focus { rowId = id }
        return isFirst
    }

    /// The system moved the focus.
    func focusMoved(to focus: Focus?) {
        self.focus = focus
        // At the opening macOS gives the focus to the first row, and the user is not there yet.
        if showsFocus, case let .account(id) = focus { rowId = id }
    }

    /// Moves the focus to the next account's row, or the one before.
    func focusRow(forward: Bool) {
        let ids = model.accounts.map(\.id)
        guard !ids.isEmpty else { return }
        let target = if let current = rowId.flatMap(ids.firstIndex) {
            ids[min(max(current + (forward ? 1 : -1), 0), ids.count - 1)]
        } else {
            forward ? ids[0] : ids[ids.count - 1]
        }
        rowId = target
        focus = .account(target)
        scrollTarget = target
    }

    /// An hour along the rail.
    func stepRail(forward: Bool) {
        guard let horizon = model.horizon else { return }
        lookAhead(to: RailLayout.hour(from: ahead, now: .now, end: Date(epochSeconds: horizon.endEpochSeconds), forward: forward))
    }

    /// The next reset on the rail, or the one before.
    func stepReset(forward: Bool) {
        lookAhead(to: RailLayout.step(from: ahead, now: .now, moments: (model.horizon?.events ?? []).map(\.date), forward: forward))
    }

    /// One step back for Escape. False when there is nothing to go back from.
    func goBack() -> Bool {
        if ahead != nil {
            lookAhead(to: nil)
        } else if expandedId != nil {
            expandedId = nil
        } else {
            return false
        }
        return true
    }
}

extension AccountUi {
    /// The session limit, or else the monthly one, when it is not the main one.
    var second: WindowUi? {
        windows.first { $0.kind == "session" && $0.id != primary?.id && !$0.isUnlimited && !$0.isInformational } ?? monthly
    }
}
