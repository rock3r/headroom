import Foundation
@testable import HeadroomApp
import HeadroomKit
import Testing

@MainActor
struct HubMoveTests {
    @Test func theUserHearsWhichAccountsDoNotGo() {
        #expect(HubMoveUi.left(Fixtures.waiting, moving: ["claude", "zai"]) == ["Work"])
        #expect(HubMoveUi.left(Fixtures.waiting, moving: ["claude", "codex", "zai"]).isEmpty)
    }

    @Test func onlyAMoveThatIsStuckIsTrouble() {
        #expect(HubTrouble.move(Fixtures.move()) == nil)
        #expect(HubTrouble.move(Fixtures.move(.sending)) == nil)
        #expect(HubTrouble.move(Fixtures.move(.asking)) == nil)
        // The accounts are still here, so nothing is stuck.
        #expect(HubTrouble.move(Fixtures.move(problem: .unreachable)) == nil)
        #expect(HubTrouble.move(Fixtures.move(.asking, problem: .unreachable))?.quiet == .giveUp)
        let removing = HubTrouble.move(Fixtures.move(.removing, problem: .couldnotremove))
        #expect(removing?.main == .tryAgain)
        #expect(removing?.quiet == nil)
    }

    @Test func thePanelShowsAMoveThatIsStuck() {
        let model = Fixtures.model(Fixtures.typical())
        #expect(model.hubTrouble == nil)
        model.hubMove = Fixtures.move(.asking, problem: .losttrack)
        #expect(model.hubTrouble != nil)
    }

    @Test func accountsThatWaitPutABadgeOnSettings() {
        let model = Fixtures.onHub(Fixtures.typical())
        #expect(!model.hubNeedsUser)
        model.hubMove = Fixtures.move()
        #expect(model.hubNeedsUser)
    }

    @Test func aMoveHasThePageForItselfUntilTheUserHasSeenTheResult() {
        for step in [HubMoveStep.sending, .asking, .removing] { #expect(Fixtures.move(step).fillsPage) }
        #expect(Fixtures.move(moved: [Fixtures.moved("a")]).fillsPage)
        #expect(!Fixtures.move().fillsPage)
        #expect(!Fixtures.move(.removing, problem: .couldnotremove).fillsPage)
    }

    @Test func resetsThatAnotherHubMayUseHaveNoButton() throws {
        let account = try #require(Fixtures.typical().first { !Fixtures.model([$0]).resetButtons($0).isEmpty })
        let model = Fixtures.model([account])
        model.hubMove = Fixtures.move(lost: ["Somebody else"])
        #expect(!model.resetButtons(account).isEmpty)
        model.hubMove = Fixtures.move(lost: [account.providerName])
        #expect(model.resetButtons(account).isEmpty)
        // A hub that this Mac has now looks after its own resets.
        let onHub = Fixtures.onHub([account])
        onHub.hubMove = model.hubMove
        #expect(!onHub.resetButtons(account).isEmpty)
    }

    @Test func aMoveTakesTheResetsAlongThatThisMacHasDealtWith() throws {
        let defaults = try #require(UserDefaults(suiteName: "headroom-handled-\(UUID().uuidString)"))
        let model = Fixtures.model([])
        #expect(model.handledResets().isEmpty)
        let keeper = ResetKeeper(model: model, defaults: defaults)
        defaults.set(["a/pool/1"], forKey: "resets.handled")
        #expect(model.handledResets() == ["a/pool/1"])
        withExtendedLifetime(keeper) {}
    }

    @Test func theUserHearsThatTheListHasChanged() {
        let reason = String(localized: HubMoveTexts.reason(.changed, account: nil))
        #expect(reason.contains("have changed"))
    }

    @Test func onlySomeMovedAccountsNeedANote() {
        #expect(HubMoveTexts.note(Fixtures.moved("a")) == nil)
        for account in [Fixtures.moved("a", isUnsure: true), Fixtures.moved("a", keptLinks: ["cursor"])] {
            #expect(HubMoveTexts.note(account) != nil)
        }
        let old = Fixtures.moved("a", wasOnHub: true)
        #expect(HubMoveTexts.note(old, in: Fixtures.move(moved: [old, Fixtures.moved("b")])) != nil)
        // The title says it about all of them.
        #expect(HubMoveTexts.note(old, in: Fixtures.move(moved: [old])) == nil)
    }

    @Test func onlyAccountsThatAreNewToTheHubCanBeChosen() {
        #expect(Fixtures.move(waiting: Fixtures.waiting(onHub: ["claude", "codex", "zai"])).isAllOnHub)
        let some = Fixtures.waiting(onHub: ["claude", "zai"])
        #expect(!Fixtures.move(waiting: some).isAllOnHub)
        #expect(HubMoveUi.names(some, onHub: false) == "Work")
        #expect(!Fixtures.move(waiting: []).isAllOnHub)
    }
}
