import AppKit
import Foundation
import HeadroomKit
import Testing
@testable import HeadroomApp

@MainActor
struct StatusContentTests {
    private let accounts = Fixtures.typical()

    private func content(
        _ style: StatusStyle, _ model: AppModel, of accountId: String? = nil, left: Bool = true, ahead: Double? = nil, now: Date = Fixtures.now
    ) -> StatusContent {
        model.statusContent(style, accountId: accountId, showsLeft: left, projection: ahead.map { model.project(Fixtures.now.addingTimeInterval($0 * 3600)) }, now: now)
    }

    /// What the menu bar says about an account: whose it is, and the characters beside the logo.
    private func said(_ content: StatusContent) -> [String] {
        guard case let .account(provider, text) = content else { return [] }
        return [provider?.id ?? "nobody", text]
    }

    private func columns(_ content: StatusContent) -> [Column] {
        if case let .skyline(columns) = content { columns } else { [] }
    }

    @Test(arguments: StatusStyle.allCases)
    func sampleNumbersNeverReachTheMenuBar(style: StatusStyle) {
        #expect(content(style, Fixtures.model(accounts, isDemo: true)) == .mark)
        #expect(content(style, Fixtures.model([])) == .mark)
    }

    @Test func columnsFillAsTheBarsDo() {
        let model = Fixtures.model(accounts)
        #expect(abs(columns(content(.skyline, model))[0].level - 0.38) < 1e-9)
        #expect(abs(columns(content(.skyline, model, left: false))[0].level - 0.62) < 1e-9)
    }

    /// Grok is at 91%, but it lasts until its reset. Claude does not.
    @Test func onlyAnAccountInTroubleIsMarked() {
        let model = Fixtures.model(accounts, outlook: Fixtures.outlook("runningOut", accounts[0], in: 9))
        #expect(columns(content(.skyline, model)).map(\.isInTrouble) == [true, false, false, false])
        let state = PanelState(model: model)
        #expect(accounts.map { account in account.primary.map { state.isInTrouble($0, of: account) } } == [true, false, false, false])
    }

    @Test func aSessionThatRanOutIsTroubleToo() {
        let account = Fixtures.account("claude", title: "Claude", limits: [Limit(used: 20), Fixtures.session(100)])
        #expect(columns(content(.skyline, Fixtures.model([account]))).map(\.isInTrouble) == [true])
    }

    @Test func showsFiveColumnsAtMost() {
        let many = (0 ..< 9).map { Fixtures.account("claude", title: "\($0)", limits: [Limit()]) }
        #expect(columns(content(.skyline, Fixtures.model(many))).count == Column.limit)
    }

    @Test func theSkylineFollowsTheRail() {
        // Grok resets in 20 hours, so it is nearly empty by then.
        #expect(abs(columns(content(.skyline, Fixtures.model(accounts), ahead: 30))[3].level - 0.94) < 1e-9)
    }

    @Test func tightestSkipsExpiredAndUnlimitedAccounts() {
        let model = Fixtures.model([
            Fixtures.account("claude", title: "Old", limits: [Limit(used: 99)], signInExpired: true),
            Fixtures.account("grok", title: "Free", limits: [Limit(used: 98, unlimited: true)]),
            Fixtures.account("codex", title: "Now", limits: [Limit(used: 70)]),
        ], outlook: Fixtures.outlook("clear"))
        #expect(said(content(.tightest, model, left: false)) == ["codex", Words.percent(70)])
        #expect(said(content(.tightest, model)) == ["codex", Words.percent(30)])
    }

    /// The account that the headline names, though Grok has less left.
    @Test func tightestAgreesWithTheHeadline() {
        let running = Fixtures.model(accounts, outlook: Fixtures.outlook("runningOut", accounts[0], in: 9))
        #expect(said(content(.tightest, running)) == ["claude", Words.percent(38)])
        #expect(said(content(.tightest, Fixtures.model(accounts, outlook: Fixtures.outlook("clear")))) == ["grok", Words.percent(9)])
    }

    @Test func tightestShowsTheLimitThatStopsTheUser() {
        let account = Fixtures.account("claude", title: "Claude", limits: [Limit(used: 20), Fixtures.session(100)])
        let model = Fixtures.model([account], outlook: Fixtures.outlook("limitReached", account, in: 2))
        #expect(said(content(.tightest, model)) == ["claude", Words.percent(0)])
    }

    @Test func theNextResetSaysWhose() {
        let model = Fixtures.model(accounts, outlook: Fixtures.outlook("clear"))
        model.overview = Fixtures.model([accounts[3]]).overview
        #expect(said(content(.nextReset, model)) == ["grok", "20h"])
        // One that is past is not counted down to.
        #expect(content(.nextReset, model, now: Fixtures.now.addingTimeInterval(21 * 3600)) == .mark)
    }

    /// Grok is the one running out, and the headline names it.
    @Test func thePickedAccountStaysWhateverTheOthersDo() {
        let model = Fixtures.model(accounts, outlook: Fixtures.outlook("runningOut", accounts[3], in: 9))
        #expect(said(content(.account, model, of: accounts[0].id)) == ["claude", Words.percent(38)])
        #expect(said(content(.account, model, of: accounts[0].id, left: false)) == ["claude", Words.percent(62)])
        #expect(said(content(.account, model, of: accounts[1].id)) == ["codex", Words.percent(79)])
    }

    /// The panel's order can follow the numbers. An item that did too would change by itself.
    @Test func withoutAPickItIsTheFirstInTheUsersOwnOrder() {
        let model = Fixtures.model(accounts)
        model.overview = Fixtures.model(accounts.reversed()).overview?.inOrder(accounts.map(\.id))
        #expect(said(content(.account, model)) == ["claude", Words.percent(38)])
        #expect(said(content(.account, model, of: "signed-out")) == ["claude", Words.percent(38)])
    }

    @Test func aPickedAccountWithoutANumberToTrustShowsNone() {
        let expired = Fixtures.account("claude", title: "Old", limits: [Limit(used: 38)], signInExpired: true)
        let unlimited = Fixtures.account("grok", title: "Free", limits: [Limit(used: 0, unlimited: true)])
        let new = Fixtures.account("muse", title: "New", limits: [])
        let model = Fixtures.model([expired, unlimited, new])
        #expect([expired, unlimited, new].map { said(content(.account, model, of: $0.id)) } == [["claude", "–"], ["grok", "–"], ["muse", "–"]])
    }

    /// The mark would become a sample in Settings, about an account that is not the user's.
    @Test func anOnlyAccountWithoutLimitsStillShowsWhoseItIs() {
        let new = Fixtures.account("muse", title: "New", limits: [])
        #expect(said(content(.account, Fixtures.model([new]), of: new.id)) == ["muse", "–"])
    }

    /// The headline is about Grok, and the logo has no name.
    @Test func theItemSaysThePickedAccountBeforeTheHeadline() {
        let old = Fixtures.account("claude", title: "Claude · old", limits: [Limit(used: 38)], signInExpired: true)
        let model = Fixtures.model(accounts + [old], outlook: Fixtures.outlook("runningOut", accounts[3], in: 9))
        let state = PanelState(model: model)
        let headline = state.headline(now: Fixtures.now).sentence
        let picked = state.itemSentence(.account, accountId: accounts[1].id, now: Fixtures.now)
        #expect(picked.hasPrefix("ChatGPT Codex: \(Words.percent(79)) left"))
        #expect(picked.hasSuffix(headline))
        #expect(state.itemSentence(.account, accountId: old.id, now: Fixtures.now).hasPrefix("Claude · old: Sign in again to update"))
        #expect(state.itemSentence(.tightest, accountId: accounts[1].id, now: Fixtures.now) == headline)
    }

    @Test func imagesFollowTheMenuBarsColour() {
        for content in [StatusContent.mark, .skyline([Column(level: 0.4)]), .account(Fixtures.provider("claude"), text: "40%"), .account(nil, text: "2h")] {
            #expect(StatusImage.image(for: content).isTemplate)
            #expect(StatusImage.image(for: content).size.height == 18)
        }
    }
}

struct WordsTests {
    @Test(arguments: [(0.0, 0), (0.0002, 0), (99.9998, 100), (0.2, 1), (49.5, 50), (99.6, 99), (100.0, 100), (104.0, 100), (-3.0, 0)])
    func aPercentageNeverHidesALimit(value: Double, shown: Int) {
        #expect(Words.whole(value) == shown)
    }

    @MainActor
    @Test func theHeadlineNeverWaitsForAMomentThatIsPast() {
        let accounts = Fixtures.typical()
        let model = Fixtures.model(accounts, outlook: Fixtures.outlook("limitReached", accounts[3], in: 1))
        let detail = Words.headline(model.horizon, now: Fixtures.now.addingTimeInterval(3700)).detail
        #expect(detail.hasPrefix("Reset "))
    }

    /// On the timeline "tomorrow" would be the day after the one that the user looks at.
    @Test func noMomentIsTomorrow() {
        let now = Calendar.current.startOfDay(for: Date(timeIntervalSince1970: 1_798_108_200)).addingTimeInterval(20 * 3600)
        let next = now.addingTimeInterval(12 * 3600)
        #expect(Words.moment(next, now: now).hasPrefix(next.formatted(.dateTime.weekday(.abbreviated))))
        #expect(Words.spokenMoment(next, now: now).hasPrefix(next.formatted(.dateTime.weekday(.wide))))
        #expect(Words.spokenMoment(now, now: now).hasPrefix("Today "))
    }

    @MainActor
    @Test func voiceOverSaysABalance() {
        let accounts = [Fixtures.account("grok", title: "Grok", limits: [], balance: BalanceUi(amount: 12, unit: "USD")),
                        Fixtures.account("zai", title: "Z.AI", limits: [])]
        let state = PanelState(model: Fixtures.model(accounts))
        #expect(state.words(accounts[0]).contains("12"))
        #expect(state.words(accounts[1]) == "No numbers yet")
    }

    @Test func aForecastIsRoundedDownToAQuarter() {
        func around(_ date: Double, now: Double) -> String {
            Words.around(Date(timeIntervalSince1970: date), now: Date(timeIntervalSince1970: now))
        }
        let quarter = Words.moment(Date(timeIntervalSince1970: 1800), now: Date(timeIntervalSince1970: 0))
        #expect(around(1800, now: 0) == "around \(quarter)")
        #expect(around(2690, now: 0) == "around \(quarter)")
        // The quarter is in the past, but the limit is not.
        #expect(around(2000, now: 1830) == "in 3 min")
        #expect(around(1000, now: 1830) == "in 1 min")
    }

    @Test @MainActor func theHeadlineSaysWhoAndWhen() throws {
        let accounts = Fixtures.typical()
        let full = Fixtures.model(accounts, outlook: Fixtures.outlook("limitReached", accounts[3], in: 20, roomiest: accounts[1]))
        let headline = Words.headline(full.horizon, now: Fixtures.now)
        #expect(headline.sentence == "Grok is at its limit")
        #expect(headline.detail.hasPrefix("Back "))
        #expect(headline.more == "ChatGPT Codex has \(Words.percent(79)) left")
        #expect(Words.headline(nil, now: Fixtures.now).name == nil)
    }

    @Test @MainActor func plentyIsOnlySaidWhenThereIsPlenty() {
        func sentence(_ used: Double) -> String {
            let model = Fixtures.model([Fixtures.account("claude", title: "Claude", limits: [Limit(used: used)])])
            return Words.headline(model.horizon, now: Fixtures.now).sentence
        }
        #expect(sentence(40) == "Plenty of headroom")
        #expect(sentence(80) == "Enough headroom")
        // It lasts until its reset, so there is nothing to warn about.
        #expect(sentence(95) == "Enough headroom")
    }

    /// The horizon is only renewed every minute.
    @Test @MainActor func aResetThatPassedIsNotTheNextOne() throws {
        let model = Fixtures.model([Fixtures.account("claude", title: "Claude", limits: [Limit(used: 40, resetsIn: 1)]),
                                    Fixtures.account("grok", title: "Grok", limits: [Limit(used: 40, resetsIn: 5)])])
        #expect(Words.headline(model.horizon, now: Fixtures.now).detail.hasPrefix("Claude resets next"))
        #expect(Words.headline(model.horizon, now: Fixtures.now.addingTimeInterval(3700)).detail.hasPrefix("Grok resets next"))
    }

    @Test @MainActor func theHeadlineOffersASpareReset() {
        let accounts = Fixtures.typical()
        let model = Fixtures.model(accounts, outlook: Fixtures.outlook("runningOut", accounts[1], in: 40, roomiest: accounts[2]))
        let headline = PanelState(model: model).headline(now: Fixtures.now)
        #expect(headline.sentence == "ChatGPT Codex is running out")
        #expect(headline.detail.hasPrefix("At its limit around "))
        #expect(headline.more == "2 spare resets")
    }

    @Test @MainActor func sampleNumbersSaySo() {
        let horizon = Fixtures.model(Fixtures.typical()).horizon
        #expect(Words.headline(horizon, isDemo: true, now: Fixtures.now).detail.hasPrefix("Sample numbers"))
    }

    @Test func theMenuBarCountsInTheLargestUnit() {
        let now = Date(timeIntervalSince1970: 1_000_000)
        func brief(_ minutes: Double) -> String { Words.brief(until: now.addingTimeInterval(minutes * 60), now: now) }
        #expect(brief(0.5) == "1m")
        #expect(brief(48) == "48m")
        #expect(brief(59.6) == "60m")
        #expect(brief(89) == "89m")
        #expect(brief(99.5) == "2h")
        #expect(brief(50 * 60) == "50h")
        #expect(brief(19 * 60 + 50) == "20h")
        #expect(brief(3 * 1440 + 60) == "3d")
    }

    @Test func timesAreWrittenOneWay() {
        let morning = Calendar.current.date(from: DateComponents(year: 2026, month: 3, day: 4, hour: 7, minute: 5))!
        #expect(Words.time(morning, locale: Locale(identifier: "en_IT")) == "07:05")
        #expect(Words.time(morning, locale: Locale(identifier: "en_GB")) == "07:05")
        #expect(Words.time(morning, locale: Locale(identifier: "en_US")).hasPrefix("7:05"))
    }

    @Test func aResetIsCountedDownToWithinSixHours() {
        let now = Date(timeIntervalSince1970: 1_000_000)
        #expect(Words.until(now.addingTimeInterval(47.5 * 60), now: now) == "in 48 min")
        #expect(Words.until(now.addingTimeInterval(200 * 60), now: now) == "in 3h 20m")
        // Not "in 60 min".
        #expect(Words.until(now.addingTimeInterval(59.5 * 60), now: now) == "in 1h")
        for hours in [-1.0, 6, 30] {
            let date = now.addingTimeInterval(hours * 3600)
            #expect(Words.until(date, now: now) == Words.moment(date, now: now))
        }
    }

    @Test func aForecastFollowsTheAverageRate() {
        let now = Date(timeIntervalSince1970: 1_000_000)
        let reset = now.addingTimeInterval(50 * 3600)
        func forecast(_ used: Double, _ expected: Double, left: Bool = true, runsOutIn hours: Double? = nil) -> String? {
            Words.forecast(used: used, expected: expected, runsOutAt: hours.map { now.addingTimeInterval($0 * 3600) }, resetsAt: reset, showsLeft: left, from: now, now: now)
        }
        // Half of the time is gone and 30% is used, so 60% is used at the reset.
        #expect(forecast(30, 50) == "At this pace, \(Words.percent(40)) left at the reset")
        #expect(forecast(30, 50, left: false) == "At this pace, \(Words.percent(60)) used at the reset")
        let limit = Words.around(now.addingTimeInterval(12.5 * 3600), now: now)
        #expect(forecast(80, 50, runsOutIn: 12.5) == "At this pace, at its limit \(limit)")
        // HeadroomKit does not say that it runs out, so neither does the row.
        #expect(forecast(52, 50) == "At this pace, just enough until the reset")
        #expect(forecast(2, 3) == nil)
        #expect(forecast(100, 50) == nil)
    }

    /// The headline, the row and the details speak about the moment that the rail is at.
    @Test @MainActor func aLookAheadSaysWhatStopsTheUserByThen() {
        let accounts = Fixtures.typical()
        func at(_ hours: Double) -> Date { Fixtures.now.addingTimeInterval(hours * 3600) }
        let out = OutageUi(accountId: accounts[0].id, accountTitle: "Claude", fromEpochSeconds: Fixtures.epoch(40, now: Fixtures.now), untilEpochSeconds: Fixtures.epoch(91, now: Fixtures.now) as KotlinLong)
        let model = Fixtures.model(accounts, outages: [out])
        func headline(_ hours: Double) -> Words.Headline { Words.headline(ahead: model.project(at(hours)), outages: [out], now: Fixtures.now) }
        #expect(headline(5).sentence == "Nothing runs out by \(Words.moment(at(5), now: Fixtures.now))")
        #expect(headline(5).detail == "Claude at its limit \(Words.around(at(40), now: Fixtures.now))")
        #expect(headline(50).sentence == "Claude is at its limit")
        #expect(headline(50).detail == "Back \(Words.moment(at(91), now: Fixtures.now))")
        #expect(headline(100).detail.hasPrefix("Claude was out from "))
    }
}

struct SyncPolicyTests {
    private let now = Date(timeIntervalSince1970: 1_000_000)

    @Test func opensWithFreshNumbers() {
        #expect(SyncPolicy.shouldRefreshOnOpen(updatedAt: nil, now: now))
        #expect(SyncPolicy.shouldRefreshOnOpen(updatedAt: now.addingTimeInterval(-121), now: now))
        #expect(!SyncPolicy.shouldRefreshOnOpen(updatedAt: now.addingTimeInterval(-60), now: now))
    }

    @Test func syncsAsOftenAsTheUserWants() {
        #expect(SyncPolicy.nextSync(last: now, minutes: 15, reset: nil, now: now) == now.addingTimeInterval(900))
        #expect(SyncPolicy.nextSync(last: nil, minutes: 15, reset: nil, now: now) == now)
        #expect(SyncPolicy.nextSync(last: now, minutes: nil, reset: now, now: now) == nil)
    }

    @Test func syncsRightAfterAReset() {
        let reset = now.addingTimeInterval(60)
        #expect(SyncPolicy.nextSync(last: now, minutes: 60, reset: reset, now: now) == reset.addingTimeInterval(SyncPolicy.resetDelay))
    }

    @Test func aSyncThatBroughtNothingIsTriedAgainSoon() {
        let retry = now.addingTimeInterval(SyncPolicy.retryDelay)
        #expect(SyncPolicy.nextSync(last: now, minutes: 15, reset: nil, retry: retry, now: now) == retry)
        #expect(SyncPolicy.nextSync(last: now, minutes: nil, reset: nil, retry: retry, now: now) == nil)
    }

    @Test func aSyncThatIsLateHappensNow() {
        #expect(SyncPolicy.nextSync(last: now.addingTimeInterval(-9000), minutes: 15, reset: nil, now: now) == now)
    }

    @Test func waitsForAResetUntilItIsSynced() {
        let past = now.addingTimeInterval(-5)
        let later = now.addingTimeInterval(500)
        #expect(SyncPolicy.awaited(current: past, upcoming: [later], now: now) == past)
        #expect(SyncPolicy.awaited(current: later.addingTimeInterval(100), upcoming: [later], now: now) == later)
        #expect(SyncPolicy.awaited(current: nil, upcoming: [], now: now) == nil)
    }
}

struct DestinationTests {
    @Test func followsLinks() throws {
        func destination(_ link: String) throws -> AppDelegate.Destination? { AppDelegate.Destination(try #require(URL(string: link))) }
        #expect(try destination("headroom://signed-in") == .signedIn)
        #expect(try destination("headroom://account/abc") == .account("abc"))
        #expect(try destination("headroom://signin/abc") == .signIn(accountId: "abc"))
        #expect(try destination("headroom://hub?id=a&at=10.0.0.1:8750") == .hub(link: "headroom://hub?id=a&at=10.0.0.1:8750"))
        #expect(try destination("headroom://resets") == .panel)
        #expect(try destination("https://example.com/account/abc") == nil)
    }
}

private extension OverviewUi {
    /// The same overview, for a user whose own order of the accounts is `ids`.
    func inOrder(_ ids: [String]) -> OverviewUi {
        OverviewUi(accounts: accounts, isDemo: isDemo, nextReset: nextReset, display: display, sort: "leastLeft", nextResetTile: nil,
                   tightestTile: nil, yourOrder: ids, nowEpochSeconds: nowEpochSeconds)
    }
}
