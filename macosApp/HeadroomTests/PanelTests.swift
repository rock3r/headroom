import AppKit
import Foundation
import HeadroomKit
import Testing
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
        #expect(PanelKey(keyCode: 15, characters: "r", modifiers: .command) == .refresh)
        #expect(PanelKey(keyCode: 43, characters: ",", modifiers: .command) == .settings)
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

    @Test func connectingCursorOutlivesThePanelOnlyInTheBrowser() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.model.cursorAccountId = accounts[3].id
        state.model.cursorStep = ServiceSignInUiWaiting(url: "https://example.com", opened: 1)
        state.didClose()
        state.prepareToOpen()
        #expect(state.isExpanded(accounts[3].id))

        state.model.cursorStep = ServiceSignInUiDone.shared
        state.didClose()
        #expect(state.model.cursorAccountId == nil)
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
        #expect(sentence(Fixtures.now).hasPrefix("Already reset"))
    }

    @Test func aSpentLimitSaysWhenItIsBack() throws {
        let spent = Fixtures.account("claude", title: "Claude", limits: [Limit(used: 100, resetsIn: 3)])
        let state = PanelState(model: Fixtures.model([spent]))
        let window = try #require(spent.primary)
        #expect(state.resetSentence(window, of: spent, at: Fixtures.now.addingTimeInterval(3 * 3600), now: Fixtures.now) == "Back in 3h")
    }

    @Test func lookingAheadKeepsTheLevelOfNowInSight() throws {
        let state = PanelState(model: Fixtures.model(accounts))
        let window = try #require(accounts[3].primary)
        state.lookAhead(to: Fixtures.now.addingTimeInterval(30 * 3600))
        #expect(state.bar(window, of: accounts[3]) == LevelBar.Value(level: 94, ghost: 9))
    }

    @Test func aResetPutsItsAccountInTheSpotlight() throws {
        let model = Fixtures.model(accounts)
        let state = PanelState(model: model)
        let reset = try #require(model.horizon?.events.first { !$0.sessionOnly })
        #expect(state.spotlight == nil)
        state.lookAhead(to: reset.date)
        #expect(state.spotlight == [reset.accountId])
        state.lookAhead(to: reset.date.addingTimeInterval(600))
        #expect(state.spotlight == nil)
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
        #expect(!state.expandedIds.isEmpty)
        #expect(state.goBack())
        #expect(state.expandedIds.isEmpty)
        #expect(!state.goBack())
    }

    @Test func openingARowLeavesTheOthersAlone() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.toggle(accounts[0].id)
        state.toggle(accounts[1].id)
        #expect(state.expandedIds == [accounts[0].id, accounts[1].id])
        state.toggle(accounts[1].id)
        #expect(state.expandedIds == [accounts[0].id])
    }

    @Test func arrowsStopAtTheEnds() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.select(forward: false)
        #expect(state.selectedId == accounts.last?.id)
        state.select(forward: true)
        #expect(state.selectedId == accounts.last?.id)
        for _ in 0 ..< 9 { state.select(forward: false) }
        #expect(state.selectedId == accounts.first?.id)
    }

    @Test func closingForgetsWhereTheUserWas() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.toggle(accounts[0].id)
        state.lookAhead(to: Fixtures.now.addingTimeInterval(3600))
        state.isFlipped = true
        state.didClose()
        #expect(state.expandedIds.isEmpty)
        #expect(state.ahead == nil)
        #expect(!state.isFlipped)
    }

    @Test func showIgnoresAnAccountThatIsGone() {
        let state = PanelState(model: Fixtures.model(accounts))
        state.show("gone")
        #expect(state.expandedIds.isEmpty)
    }
}
