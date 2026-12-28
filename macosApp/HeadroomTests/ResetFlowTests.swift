import Foundation
import HeadroomKit
import Testing
@testable import HeadroomApp

/// The way in and out of using a reset. The steps are HeadroomKit's, and set by hand here: no test
/// starts a real one.
@MainActor
struct ResetFlowTests {
    private let model = Fixtures.model(Fixtures.typical())
    private var pool: ResetPoolUi { Fixtures.resets(2).pools[0] }

    private func show(_ step: any RedeemUi) {
        model.resetFlow.begin(accountId: "codex", askForMore: false)
        model.redeemStep = step
    }

    @Test func aResetNamesLimitsAsTheUserKnowsThem() {
        #expect(RedeemTexts.refills(["five_hour", "weekly_limits"]) == "your 5-hour session and your weekly limits")
        #expect(RedeemTexts.refills(["weekly_scoped_fable"]) == "your weekly Fable limit")
        #expect(RedeemTexts.refills(["weekly_scoped_claude_code"]) == "your weekly Claude code limit")
        #expect(Fixtures.launchResets().pools.map(SpareResetTexts.title) == [
            "Refills weekly limits", "Refills weekly Fable limit", "Refills weekly Fable limit", "Refills weekly Fable limit",
        ])
    }

    @Test func noFlowIsOpenAtFirst() {
        #expect(!model.isUsingReset)
        #expect(model.resetAccountId == nil)
    }

    @Test func theFlowBelongsToItsAccount() {
        show(RedeemUiConfirm(pool: pool, canGoBack: false, keepsWeeklyDay: false, mayHaveUsedOne: false, usedAtEpochSeconds: nil))
        #expect(model.resetAccountId == "codex")
    }

    @Test func nothingClosesTheFlowWhileTheProviderWorks() {
        show(RedeemUiResetting(pool: pool))
        #expect(model.isResetBusy)
        #expect(!model.stepBackInReset())
        model.closeReset()
        model.leaveReset()
        #expect(model.resetAccountId == "codex")
    }

    @Test func aSecondResetCannotStartWhileOneIsOnItsWay() {
        show(RedeemUiResetting(pool: pool))
        model.startReset(accountId: "grok", askForMore: false)
        #expect(model.resetAccountId == "codex")
    }

    @Test func escapeLeavesTheConfirmation() {
        show(RedeemUiConfirm(pool: pool, canGoBack: false, keepsWeeklyDay: false, mayHaveUsedOne: false, usedAtEpochSeconds: nil))
        #expect(model.stepBackInReset())
        #expect(model.resetFlow.accountId == nil)
    }

    /// The reset may have been used, so the way to find out must not go away with a stray click.
    @Test(arguments: ["unconfirmed", "failed"])
    func aResultThatNeedsAnAnswerStays(outcome: String) {
        show(finished(outcome))
        model.leaveReset()
        #expect(model.resetAccountId == "codex")
        #expect(!model.stepBackInReset())
        #expect(model.resetAccountId == "codex")
        // Its own button closes it.
        model.closeReset()
        #expect(model.resetFlow.accountId == nil)
    }

    @Test func aSuccessGoesWhenThePanelCloses() {
        show(finished("success"))
        model.leaveReset()
        #expect(model.resetFlow.accountId == nil)
    }

    @Test func aNewFlowDoesNotShowTheLastResult() {
        show(finished("failed"))
        model.startReset(accountId: "grok", askForMore: false)
        #expect(model.redeemStep is RedeemUiIdle)
    }

    /// The numbers from before still offer the reset that is gone.
    @Test func aUsedResetSettlesWithTheNextNumbers() throws {
        let before = Fixtures.account("codex", title: "Codex", limits: [Limit(used: 100)], id: "codex")
        let after = Fixtures.account("codex", title: "Codex", limits: [Limit(used: 0)], id: "codex", updated: 0.01)
        model.overview = Fixtures.model([before]).overview
        show(finished("success"))
        model.redeemStepChanged(from: RedeemUiResetting(pool: pool))
        #expect(model.isSettling(before))
        #expect(!model.isSettling(after))
        #expect(!model.isSettling(Fixtures.typical()[3]))
    }

    @Test func theFlowWaitsForThePanelAfterASignIn() {
        show(RedeemUiSignInRequired.shared)
        model.resetFlow.isRenewingZCode = true
        model.zCodeStep = ServiceSignInUiDone.shared
        model.continueAfterZCode()
        #expect(model.resetFlow.isRenewingZCode)
        model.isPanelOpen = true
        model.continueAfterZCode()
        #expect(!model.resetFlow.isRenewingZCode)
    }

    private func finished(_ outcome: String) -> RedeemUiFinished {
        RedeemUiFinished(outcome: outcome, resetsLeft: nil, retryAfterEpochSeconds: nil,
                         canTryAgain: outcome == "failed", canCheckAgain: false,
                         canUseAnother: outcome == "unconfirmed")
    }

    @Test func theFlowOutlivesThePanelWhileTheUserSignsIn() {
        show(RedeemUiSignInRequired.shared)
        let steps: [any ServiceSignInUi] = [ServiceSignInUiStarting.shared, ServiceSignInUiReading.shared]
        for step in steps {
            model.zCodeStep = step
            model.leaveReset()
            #expect(model.resetAccountId == "codex")
        }
    }

    @Test func aResultThatArrivesTwiceStartsTheWaitOnce() {
        show(finished("success"))
        model.redeemStepChanged(from: RedeemUiResetting(pool: pool))
        #expect(model.resetFlow.settling?.accountId == "codex")
        model.resetFlow.settling = nil
        model.redeemStepChanged(from: finished("success"))
        #expect(model.resetFlow.settling == nil)
    }

    @Test func aStartForAnotherAccountForgetsTheChoiceToSignIn() {
        model.resetFlow.startsSignIn = true
        model.resetFlow.begin(accountId: "grok", askForMore: false)
        #expect(!model.resetFlow.startsSignIn)
    }
}
