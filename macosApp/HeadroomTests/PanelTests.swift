import AppKit
import Foundation
import HeadroomKit
import SwiftUI
import Testing
import UserNotifications
@testable import HeadroomApp

struct PanelPlacementTests {
    private let visible = CGRect(x: 0, y: 80, width: 1440, height: 795)
    private let size = CGSize(width: 344, height: 500)

    @Test func hangsUnderTheItem() {
        let card = PanelPlacement.card(size: size, anchor: CGRect(x: 900, y: 875, width: 30, height: 24), visible: visible)
        #expect(card.midX == 915)
        #expect(card.maxY == CGFloat(875 - PanelPlacement.gap))
    }

    @Test(arguments: [(1420.0, 1440 - 8 - 344.0), (0.0, 8.0)])
    func staysOnTheScreen(x: Double, expected: Double) {
        let card = PanelPlacement.card(size: size, anchor: CGRect(x: x, y: 875, width: 20, height: 24), visible: visible)
        #expect(card.minX == CGFloat(expected))
    }

    @Test func isNeverTallerThanTheScreen() {
        let anchor = CGRect(x: 700, y: 875, width: 30, height: 24)
        let height = PanelPlacement.maxHeight(anchor: anchor, visible: visible)
        #expect(height <= visible.height * PanelPlacement.share)
        let card = PanelPlacement.card(size: CGSize(width: 344, height: 5000), anchor: anchor, visible: visible)
        #expect(card.minY >= visible.minY + PanelPlacement.screenMargin)
    }

    @Test func worksOnAScreenLeftOfTheMainOne() {
        let left = CGRect(x: -1920, y: 200, width: 1920, height: 1050)
        let card = PanelPlacement.card(size: size, anchor: CGRect(x: -30, y: 1250, width: 24, height: 24), visible: left)
        #expect(card.maxX == -8)
    }

    /// As macOS 27 reports an item that a menu bar manager hides.
    @Test func aHiddenItemHasNoPlace() {
        let screen = CGRect(x: 0, y: 0, width: 1728, height: 1117)
        #expect(!PanelPlacement.isInMenuBar(CGRect(x: 0, y: 0, width: 24, height: 0), screen: screen))
        #expect(!PanelPlacement.isInMenuBar(CGRect(x: -3000, y: 1085, width: 24, height: 32), screen: screen))
        #expect(PanelPlacement.isInMenuBar(CGRect(x: 1400, y: 1085, width: 24, height: 32), screen: screen))
    }

    @Test func growsOutOfTheItemEvenAtTheEdge() {
        let anchor = CGRect(x: 1400, y: 875, width: 20, height: 24)
        let card = PanelPlacement.card(size: size, anchor: anchor, visible: visible)
        #expect(abs(card.minX + PanelPlacement.origin(card: card, anchor: anchor) * card.width - anchor.midX) < 0.001)
    }
}

struct PanelKeyTests {
    @Test func readsTheKeys() {
        #expect(PanelKey(keyCode: 53, characters: nil, modifiers: []) == .back)
        #expect(PanelKey(keyCode: 124, characters: nil, modifiers: [.numericPad, .function]) == .later)
        #expect(PanelKey(keyCode: 124, characters: nil, modifiers: [.option, .numericPad, .function]) == .nextReset)
        #expect(PanelKey(keyCode: 123, characters: nil, modifiers: [.option, .numericPad, .function]) == .previousReset)
        #expect(PanelKey(keyCode: 36, characters: "\r", modifiers: []) == .activate)
        #expect(PanelKey(keyCode: 15, characters: "r", modifiers: .command) == .refresh)
        #expect(PanelKey(keyCode: 43, characters: ",", modifiers: .command) == .settings)
        #expect(PanelKey(keyCode: 8, characters: "c", modifiers: .command) == .copy)
    }

    @Test func leavesOtherKeysAlone() {
        #expect(PanelKey(keyCode: 15, characters: "r", modifiers: []) == nil)
        #expect(PanelKey(keyCode: 15, characters: "r", modifiers: [.command, .shift]) == nil)
        #expect(PanelKey(keyCode: 125, characters: nil, modifiers: .option) == nil)
    }
}

@MainActor
struct PanelStateTests {
    private let accounts = Fixtures.typical()

    @Test func showsTheOldLevelFirstWhenANumberChanged() throws {
        let model = Fixtures.model(accounts)
        let state = PanelState(model: model)
        state.prepareToOpen()
        state.reveal()
        state.didClose()

        let changed = Fixtures.account("claude", title: "Claude", limits: [Limit(used: 80, resetsIn: 91)])
        model.overview = Fixtures.model([changed]).overview
        state.prepareToOpen()
        let window = try #require(changed.primary)
        // The number is right at once. Only the bar starts from where it was.
        #expect(state.used(window, of: changed) == 80)
        #expect(state.bar(window, of: changed) == LevelBar.Value(level: 38, ghost: 38))
        state.reveal()
        // What went stays visible, until the panel closes.
        #expect(state.bar(window, of: changed) == LevelBar.Value(level: 20, ghost: 38))
        state.didClose()
        #expect(state.bar(window, of: changed) == LevelBar.Value(level: 20))
    }

    @Test(arguments: [true, false])
    func doesNotMoveWithoutANewNumber(isFirstOpening: Bool) throws {
        let state = PanelState(model: Fixtures.model(accounts))
        if !isFirstOpening { state.didClose() }
        state.prepareToOpen()
        #expect(state.isCaughtUp)
        let window = try #require(accounts[0].primary)
        #expect(state.bar(window, of: accounts[0]).ghost == state.bar(window, of: accounts[0]).level)
    }

    /// With "Only when I open Headroom" every number comes in while the panel is open.
    @Test func whatChangesWhileThePanelIsOpenLeavesItsMark() throws {
        let model = Fixtures.model([Fixtures.account("claude", title: "Claude", limits: [Limit(used: 60, resetsIn: 91)])])
        let state = PanelState(model: model)
        state.prepareToOpen()
        let changed = Fixtures.account("claude", title: "Claude", limits: [Limit(used: 80, resetsIn: 91)])
        model.overview = Fixtures.model([changed]).overview
        #expect(state.bar(try #require(changed.primary), of: changed) == LevelBar.Value(level: 20, ghost: 40))
    }

    @Test func newNumbersReachTheMomentTheRailIsAt() throws {
        func account(_ used: Double) -> AccountUi { Fixtures.account("claude", title: "Claude", limits: [Limit(used: used, resetsIn: 91)]) }
        let model = Fixtures.model([account(20)])
        let state = PanelState(model: model)
        state.lookAhead(to: Fixtures.now.addingTimeInterval(3600))
        let window = try #require(account(20).primary)
        #expect(state.used(window, of: account(20)) == 27)
        model.project = Fixtures.model([account(40)]).project
        state.numbersChanged()
        #expect(state.used(window, of: account(40)) == 54)
        #expect(state.ahead != nil)
    }

    @Test func theKeyboardOpensWithoutAnyMovement() {
        let model = Fixtures.model(accounts)
        let state = PanelState(model: model)
        state.didClose()
        model.overview = Fixtures.model([Fixtures.account("claude", title: "Claude", limits: [Limit(used: 80, resetsIn: 91)])]).overview
        state.prepareToOpen(showChanges: false)
        #expect(state.before == nil)
        #expect(state.isCaughtUp)
    }

    @Test func optionFlipsUsedAndLeft() {
        let state = PanelState(model: Fixtures.model(accounts, display: "left"))
        #expect(state.showsLeft)
        state.isFlipped = true
        #expect(!state.showsLeft)
    }

    @Test func lookingAheadShowsTheForecastAndGoesBack() throws {
        let state = PanelState(model: Fixtures.model(accounts))
        let grok = accounts[3]
        let window = try #require(grok.primary)
        state.lookAhead(to: Fixtures.now.addingTimeInterval(30 * 3600))
        #expect(state.lastReset(window, of: grok) == window.resetsAtEpochSeconds.map { Date(epochSeconds: $0.int64Value) })
        #expect(state.used(window, of: grok) == 6)
        state.lookAhead(to: nil)
        #expect(state.used(window, of: grok) == 91)
        #expect(state.lastReset(window, of: grok) == nil)
    }

    @Test func aResetIsNeverStillToComeOnceItIsPast() throws {
        let state = PanelState(model: Fixtures.model(accounts))
        let window = try #require(accounts[3].primary)
        let date = Date(epochSeconds: try #require(window.resetsAtEpochSeconds?.int64Value))
        func sentence(_ now: Date) -> String { state.resetSentence(window, of: accounts[3], at: date, now: now) }
        #expect(sentence(Fixtures.now).hasPrefix("Resets "))
        #expect(sentence(date.addingTimeInterval(5)).hasPrefix("Reset "))
        state.lookAhead(to: date.addingTimeInterval(3600))
        #expect(sentence(Fixtures.now).hasPrefix("Reset "))
    }

    @Test func aSpentLimitSaysWhenItIsBack() throws {
        let spent = Fixtures.account("claude", title: "Claude", limits: [Limit(used: 100, resetsIn: 3)])
        let state = PanelState(model: Fixtures.model([spent]))
        let window = try #require(spent.primary)
        #expect(state.resetSentence(window, of: spent, at: Fixtures.now.addingTimeInterval(3 * 3600), now: Fixtures.now) == "Back in 3h")
    }

    /// One moment at a time: no trace of now beside it.
    @Test func lookingAheadShowsOnlyThatMoment() throws {
        let state = PanelState(model: Fixtures.model(accounts))
        let window = try #require(accounts[3].primary)
        state.lookAhead(to: Fixtures.now.addingTimeInterval(30 * 3600))
        #expect(state.bar(window, of: accounts[3]) == LevelBar.Value(level: 94))
    }

    @Test func aSessionThatEndedHasNothingToShow() throws {
        let state = PanelState(model: Fixtures.model(accounts))
        let claude = accounts[0]
        let session = try #require(claude.second)
        #expect(!state.isOver(session, of: claude))
        #expect(state.words(claude).contains("session \(Words.percent(82)) left"))
        state.lookAhead(to: Fixtures.now.addingTimeInterval(3 * 3600))
        #expect(state.isOver(session, of: claude))
        #expect(!state.isOver(try #require(claude.primary), of: claude))
        #expect(!state.words(claude).contains("session"))
    }

    @Test func aResetPointsAtItsAccount() throws {
        let model = Fixtures.model(accounts)
        let state = PanelState(model: model)
        let reset = try #require(model.horizon?.events.first { !$0.sessionOnly })
        #expect(!state.isAtReset(of: reset.accountId))
        state.lookAhead(to: reset.date)
        #expect(accounts.filter { state.isAtReset(of: $0.id) }.map(\.id) == [reset.accountId])
        #expect(state.spokenMoment(now: Fixtures.now) == "\(Words.spokenMoment(reset.date, now: Fixtures.now)), \(reset.accountTitle) resets")
        state.lookAhead(to: reset.date.addingTimeInterval(600))
        #expect(!state.isAtReset(of: reset.accountId))
        state.lookAhead(to: nil)
        #expect(state.spokenMoment(now: Fixtures.now) == "Now")
    }

    @Test func tellsWhenTheRailPassesAReset() throws {
        let model = Fixtures.model(accounts)
        let state = PanelState(model: model)
        let reset = try #require(model.horizon?.events.first?.date)
        #expect(state.lookAhead(to: reset.addingTimeInterval(-60)) == 0)
        #expect(state.lookAhead(to: reset) == 1)
        #expect(state.lookAhead(to: reset.addingTimeInterval(60)) == 0)
        // And on the way back.
        #expect(state.lookAhead(to: reset.addingTimeInterval(-60)) == 1)
    }

    @Test func escapeGoesBackOneStepAtATime() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.toggle(accounts[0].id)
        state.lookAhead(to: Fixtures.now.addingTimeInterval(3600))
        #expect(state.goBack())
        #expect(state.ahead == nil)
        #expect(state.expandedId != nil)
        #expect(state.goBack())
        #expect(state.expandedId == nil)
        #expect(!state.goBack())
    }

    @Test func onlyOneRowIsOpen() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.toggle(accounts[0].id)
        state.toggle(accounts[1].id)
        #expect(state.expandedId == accounts[1].id)
        state.toggle(accounts[1].id)
        #expect(state.expandedId == nil)
        state.toggle(accounts[0].id)
        // As a notification does.
        state.show(accounts[2].id)
        #expect(state.expandedId == accounts[2].id)
        state.show(accounts[2].id)
        #expect(state.expandedId == accounts[2].id)
    }

    @Test func arrowsStopAtTheEnds() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.focusRow(forward: false)
        #expect(state.focus == .account(accounts[3].id))
        state.focusRow(forward: true)
        #expect(state.focus == .account(accounts[3].id))
        for _ in 0 ..< 9 { state.focusRow(forward: false) }
        #expect(state.focus == .account(accounts[0].id))
    }

    @Test func aRingShowsOnlyForTheKeyboard() {
        let state = PanelState(model: Fixtures.model(accounts))
        // macOS focuses the first row when the panel opens.
        state.focusMoved(to: .account(accounts[0].id))
        #expect(!state.showsFocus)
        #expect(state.rowId == nil)
        #expect(state.showsFirstFocus())
        #expect(state.showsFocus)
        #expect(state.rowId == accounts[0].id)
        // The next Tab goes on to the next control.
        #expect(!state.showsFirstFocus())
        state.usesPointer()
        #expect(!state.showsFocus)
        // The arrow keys go on from the row that the pointer was at.
        state.toggle(accounts[2].id)
        state.usesKeyboard()
        state.focusRow(forward: true)
        #expect(state.focus == .account(accounts[3].id))
    }

    @Test func closingForgetsWhereTheUserWas() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.toggle(accounts[0].id)
        state.lookAhead(to: Fixtures.now.addingTimeInterval(3600))
        state.isFlipped = true
        state.didClose()
        #expect(state.expandedId == nil)
        #expect(state.ahead == nil)
        #expect(!state.isFlipped)
    }

    @Test func showIgnoresAnAccountThatIsGone() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.show("gone")
        #expect(state.expandedId == nil)
    }
}

@MainActor
struct RowWordsTests {
    @Test func aRowIsSaidInOrder() throws {
        let accounts = Fixtures.typical()
        let codex = accounts[1]
        let state = PanelState(model: Fixtures.model(accounts, outlook: Fixtures.outlook("runningOut", codex, in: 40)))
        let reset = Words.until(Date(epochSeconds: try #require(codex.primary?.resetsAtEpochSeconds?.int64Value)), now: Fixtures.now)
        let end = Words.around(Date(epochSeconds: Fixtures.epoch(40, now: Fixtures.now)), now: Fixtures.now)
        #expect(state.words(codex, now: Fixtures.now) ==
            "\(Words.percent(79)) left, at its limit \(end), resets \(reset), session \(Words.percent(36)) left, 2 spare resets")
        #expect(state.sentence(codex).hasPrefix("ChatGPT Codex: "))
    }

    @Test func spareResetsAreCountedInPlainWords() {
        #expect(Words.spareResets(1) == "1 spare reset")
        #expect(Words.spareResets(2) == "2 spare resets")
    }

    @Test func theButtonsFollowWhatTheProviderAllows() {
        let accounts = Fixtures.typical()
        let model = Fixtures.model(accounts)
        #expect(model.resetButtons(accounts[1]) == [.use])
        #expect(model.resetButtons(accounts[0]).isEmpty)
        // Headroom is using it by itself.
        model.automaticResetAccountId = accounts[1].id
        #expect(model.resetButtons(accounts[1]).isEmpty)
        #expect(Fixtures.model(accounts, isDemo: true).resetButtons(accounts[1]).isEmpty)
    }

    @Test func anUnclearAttemptCanBeOpenedWithoutAnyResetLeft() {
        func buttons(_ resets: AccountResetsUi) -> [ResetButton] {
            let account = Fixtures.account("codex", title: "ChatGPT Codex", limits: [Fixtures.session(20)], resets: resets)
            return Fixtures.model([account]).resetButtons(account)
        }
        #expect(buttons(Fixtures.resets(0)).isEmpty)
        #expect(buttons(Fixtures.resets(0, isUnclear: true)) == [.check])
        // It has to be settled before the next one.
        #expect(buttons(Fixtures.resets(2, isUnclear: true)) == [.check])
    }
}

/// What the bells and the switches in Settings show, and what a click on a bell does.
@MainActor
struct NotificationPermissionTests {
    /// macOS, with an answer that the user gives when it asks.
    @MainActor
    private final class System {
        var status = UNAuthorizationStatus.notDetermined
        var answer = UNAuthorizationStatus.authorized
        var requests = 0
        var openings = 0

        var access: NotificationAccess {
            NotificationAccess(
                status: { self.status },
                request: {
                    self.requests += 1
                    self.status = self.answer
                },
                openSettings: { self.openings += 1 }
            )
        }
    }

    private let system = System()

    @Test func nothingIsOnBeforeMacOSHasSaid() async {
        let permission = NotificationPermission(system.access)
        #expect(!permission.isAllowed && !permission.canAsk && !permission.isDenied)
        await permission.update()
        #expect(!permission.isAllowed)
        #expect(permission.canAsk)
    }

    @Test func aBellAsksMacOSFirst() async throws {
        let permission = NotificationPermission(system.access)
        await permission.update()
        let account = Fixtures.typical()[0]
        Fixtures.model([account]).toggleAlerts(account, permission: permission)
        for _ in 0 ..< 50 where !permission.isAllowed { try await Task.sleep(for: .milliseconds(10)) }
        #expect(permission.isAllowed)
        #expect(system.requests == 1)
    }

    @Test func afterARefusalABellLeadsToSystemSettings() async {
        system.answer = .denied
        let permission = NotificationPermission(system.access)
        await permission.request()
        #expect(permission.isDenied && !permission.isAllowed)
        let account = Fixtures.typical()[0]
        Fixtures.model([account]).toggleAlerts(account, permission: permission)
        #expect(system.openings == 1)
        // macOS asks only once.
        await permission.request()
        #expect(system.requests == 1)
    }

    @Test func anAccountHasOneNextAlert() throws {
        let account = Fixtures.typical()[0]
        #expect(account.alertsOn && account.canAlert)
        // Its session has not run out, so the weekly limit comes first.
        #expect(account.nextAlert(after: Fixtures.now) == Date(epochSeconds: try #require(account.primary?.resetsAtEpochSeconds?.int64Value)))
        let out = Fixtures.account("claude", title: "Claude", limits: [Limit(used: 20, alertOn: true), Fixtures.session(100, in: 2)])
        #expect(out.nextAlert(after: Fixtures.now) == Date(epochSeconds: Fixtures.epoch(2, now: Fixtures.now)))
        #expect(!Fixtures.account("grok", title: "Grok", limits: [Fixtures.session(20)]).canAlert)
    }
}

@MainActor
struct CursorTests {
    @Test func cursorGoesWithAGrokAccount() {
        func offer(_ accounts: [AccountUi]) -> CursorOffer { Fixtures.model(accounts).cursorOffer }
        #expect(offer([Fixtures.typical()[0]]) == .needsGrok)
        #expect(offer([Fixtures.grok(cursor: "notLinked")]) == .open)
        #expect(offer([Fixtures.grok(cursor: nil)]) == .connected)
        // One limit for both: there is nothing to connect, and nothing is connected either.
        #expect(offer([Fixtures.grok(cursor: nil, sharesCursor: true)]) == .included)
        #expect(offer([Fixtures.grok("Work", cursor: nil, sharesCursor: true), Fixtures.grok("Home", cursor: nil)]) == .connected)
        #expect(offer([Fixtures.grok("Work", cursor: nil), Fixtures.grok("Home", cursor: "notLinked")]) == .open)
        #expect(offer([Fixtures.grok(cursor: "notLinked", signInExpired: true)]) == .needsGrokSignIn)
        #expect(Fixtures.model([Fixtures.grok(cursor: "notLinked")], isDemo: true).cursorOffer == .needsGrok)
    }

    @Test func aSharedLimitSaysWhatEachOneUsed() {
        #expect(SharedLimitLine.detail([]) == "Your plan has one limit for all three.")
        #expect(SharedLimitLine.detail([("Grok", 12.4), ("Cursor", 7.6)]).hasSuffix("Used so far: Grok 12%, Cursor 8%."))
    }

    /// The same margin at the bottom as at the top, however many providers there are.
    @Test func thePickerIsAsTallAsItsTiles() {
        let model = Fixtures.model(Fixtures.typical())
        #expect(SignInWindow.height(of: model) >= SignInWindow.minHeight)
        #expect(SignInWindow.height(of: model) < 700)
    }
}

@MainActor
struct TroubleMarkTests {
    @Test func `a limit in trouble has no exclamation mark unless macOS asks for signs beside colours`() {
        ImageRenderer(content: TroubleMark(size: 13)).render { size, _ in #expect(size == .zero) }
    }
}
