import Foundation
import HeadroomKit
import Testing
import UserNotifications
@testable import HeadroomApp

/// What Headroom says about the resets it uses or offers, and when it may use one by itself.
@MainActor
struct ResetKeeperTests {
    private let expiry = Date(timeIntervalSince1970: 1_790_000_000)

    private func minutesBefore(_ minutes: Double) -> Date { expiry.addingTimeInterval(-60 * minutes) }

    private func result(
        _ outcome: String, again: Bool = false, back: [ReturnedUi] = [ReturnedUi(label: "Weekly", percent: 42.4)]
    ) -> AutoResetUi {
        AutoResetUi(
            key: "codex/p/1/1", accountId: "codex", accountName: "ChatGPT Codex", outcome: outcome, isTriedAgain: again,
            expiresAtEpochSeconds: Int64(expiry.timeIntervalSince1970), givenBack: back
        )
    }

    private func offer(limits: [String], stillOut: [String] = [], back: Int64? = 1_790_000_000) -> UNNotificationContent {
        ResetNotices.offer(ResetOfferUi(
            id: "offer:claude/seven_day", accountId: "claude", accountName: "Claude", limits: limits,
            stillOut: stillOut, backAtEpochSeconds: back.map { KotlinLong(longLong: $0) }
        )).content
    }

    // MARK: Using a reset by itself

    @Test func nothingIsUsedUnlessTheUserChoseATime() throws {
        let defaults = try #require(UserDefaults(suiteName: "reset-keeper-tests"))
        defer { defaults.removePersistentDomain(forName: "reset-keeper-tests") }
        ResetHabits.register(in: defaults)
        #expect(ResetHabits.minutes(in: defaults) == 0)
        #expect(ResetHabits.offers(in: defaults))
        defaults.set(30, forKey: ResetHabits.useBeforeKey)
        #expect(ResetHabits.minutes(in: defaults) == 30)
        // Not a choice, so not something the user asked for.
        defaults.set(1440, forKey: ResetHabits.useBeforeKey)
        #expect(ResetHabits.minutes(in: defaults) == 0)
    }

    @Test func aUsedResetSaysWhatCameBack() throws {
        let content = try #require(ResetNotices.outcome(result("success"))).content
        #expect(content.title.contains("ChatGPT Codex"))
        #expect(content.body.contains("\(Words.percent(42)) of Weekly"))
        #expect(content.userInfo["accountId"] as? String == "codex")
    }

    @Test func aResetThatDidNothingSaysNothing() {
        #expect(ResetNotices.outcome(result("nothingToReset")) == nil)
        #expect(ResetNotices.outcome(result("noCredit")) == nil)
    }

    @Test func aFailureThatIsTriedAgainIsMentionedOnce() {
        var tries = ResetTries()
        let said = (0 ..< 20).filter { tries.notice(for: result("notSynced", again: true), now: minutesBefore(20 - Double($0))) != nil }
        #expect(said == [ResetTries.enough - 1])
    }

    @Test func aFailureIsMentionedAtOnceWhenTimeIsShortOrTheUserIsNeeded() {
        var tries = ResetTries()
        #expect(tries.notice(for: result("failed", again: true), now: minutesBefore(2)) != nil)
        var others = ResetTries()
        #expect(others.notice(for: result("signInAgain", again: true), now: minutesBefore(50)) != nil)
        #expect(others.notice(for: result("signInAgain", again: true), now: minutesBefore(49)) == nil)
    }

    @Test func aResetThatExpiresWhileItFailsIsReportedOnce() {
        var tries = ResetTries()
        _ = tries.notice(for: result("failed", again: true), now: minutesBefore(1))
        #expect(tries.lost(now: minutesBefore(0.5)).isEmpty)
        #expect(tries.lost(now: expiry).count == 1)
        #expect(tries.lost(now: expiry).isEmpty)
    }

    @Test func aResetThatWorkedInTheEndIsNotReportedAsLost() {
        var tries = ResetTries()
        _ = tries.notice(for: result("failed", again: true), now: minutesBefore(2))
        _ = tries.notice(for: result("success"), now: minutesBefore(1))
        #expect(tries.lost(now: expiry).isEmpty)
    }

    @Test func aResetThatTheUserUsedIsNotReportedAsLost() {
        var tries = ResetTries()
        _ = tries.notice(for: result("failed", again: true), now: minutesBefore(20))
        // The next run does not find it any more.
        tries.keep([], now: minutesBefore(19))
        #expect(tries.lost(now: expiry).isEmpty)
    }

    @Test func waitingIsNoTryButItsEndIsReported() {
        var tries = ResetTries()
        let said = (0 ... 16).filter { tries.notice(for: result("waiting", again: true), now: minutesBefore(20 - Double($0))) != nil }
        #expect(said.isEmpty)
        #expect(tries.notice(for: result("waiting", again: true), now: minutesBefore(3)) != nil)
        tries.keep([], now: minutesBefore(1))
        #expect(tries.lost(now: expiry).count == 1)
    }

    @Test(arguments: ["unconfirmed", "signInAgain", "ineligible", "cooldown", "blocked"])
    func aResetThatHeadroomGivesUpOnIsNeverSilent(outcome: String) {
        #expect(ResetNotices.outcome(result(outcome)) != nil)
    }

    /// It may have worked, so "it did not work" would be wrong.
    @Test func aLostResetThatWasNeverConfirmedMayHaveBeenUsed() {
        #expect(ResetNotices.lost(result("unconfirmed", again: true)).content.title.contains("may have been used"))
        #expect(ResetNotices.lost(result("failed", again: true)).content.title.contains("expired"))
    }

    // MARK: Offering one

    @Test func anOfferNamesTheLimitAndLeadsToItsReset() {
        let content = offer(limits: ["Weekly"])
        #expect(content.title.contains("Weekly"))
        #expect(content.userInfo["accountId"] as? String == "claude")
        #expect(content.userInfo[ResetNotices.offerKey] as? Bool == true)
        #expect(content.categoryIdentifier == ResetNotices.offerCategory)
    }

    @Test func anOfferSaysWhatTheResetLeavesOut() {
        #expect(offer(limits: ["Weekly"], stillOut: ["Weekly · Fable"]).body.contains("Weekly · Fable"))
        #expect(!offer(limits: ["Weekly"]).body.contains("does not cover"))
    }

    @Test func noLinkLeadsToAReset() throws {
        for link in ["headroom://reset/codex", "headroom://account/codex", "headroom://reset/codex/p"] {
            let url = try #require(URL(string: link))
            if case .offeredReset = AppDelegate.Destination(url) { Issue.record("\(link) starts a reset") }
        }
    }
}
