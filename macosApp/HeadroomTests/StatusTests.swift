import AppKit
import Foundation
import HeadroomKit
import Testing
@testable import HeadroomApp

@MainActor
struct StatusContentTests {
    private let accounts = Fixtures.typical()

    private func content(_ style: StatusStyle, _ accounts: [AccountUi], demo: Bool = false, left: Bool = true, next: Date? = nil) -> StatusContent {
        StatusContent(style: style, accounts: accounts, isDemo: demo, showsLeft: left, nextReset: next, now: Fixtures.now)
    }

    @Test(arguments: StatusStyle.allCases)
    func sampleNumbersNeverReachTheMenuBar(style: StatusStyle) {
        #expect(content(style, accounts, demo: true, next: Fixtures.now.addingTimeInterval(60)) == .mark)
        #expect(content(style, []) == .mark)
    }

    @Test func columnsFillAsTheBarsDo() {
        guard case let .skyline(left) = content(.skyline, accounts), case let .skyline(used) = content(.skyline, accounts, left: false)
        else { Issue.record("Not a skyline"); return }
        #expect(abs(left[0].level - 0.38) < 1e-9)
        #expect(abs(used[0].level - 0.62) < 1e-9)
        #expect(left.map(\.urgent) == [false, false, false, true])
    }

    @Test func showsFiveColumnsAtMost() {
        let many = (0 ..< 9).map { Fixtures.account("claude", title: "\($0)", limits: [Limit()]) }
        guard case let .skyline(columns) = content(.skyline, many) else { Issue.record("Not a skyline"); return }
        #expect(columns.count == Column.limit)
    }

    @Test func theSkylineFollowsTheRail() {
        let model = Fixtures.model(accounts)
        let then = model.project(Fixtures.now.addingTimeInterval(30 * 3600))
        let content = StatusContent(style: .skyline, accounts: accounts, isDemo: false, showsLeft: true, nextReset: nil, projection: then, now: Fixtures.now)
        guard case let .skyline(columns) = content else { Issue.record("Not a skyline"); return }
        // Grok resets in 20 hours, so it is nearly empty by then.
        #expect(abs(columns[3].level - 0.94) < 1e-9)
        #expect(!columns[3].urgent)
    }

    @Test func tightestSkipsExpiredAndUnlimitedAccounts() {
        let accounts = [
            Fixtures.account("claude", title: "Old", limits: [Limit(used: 99)], signInExpired: true),
            Fixtures.account("grok", title: "Free", limits: [Limit(used: 98, unlimited: true)]),
            Fixtures.account("codex", title: "Now", limits: [Limit(used: 70)]),
        ]
        #expect(content(.tightest, accounts, left: false) == .ring(level: 0.7, text: Words.percent(70)))
        #expect(content(.tightest, accounts) == .ring(level: 0.3, text: Words.percent(30)))
    }

    @Test func aPastResetIsNotCountedDownTo() {
        #expect(content(.nextReset, accounts, next: Fixtures.now.addingTimeInterval(-5)) == .mark)
        #expect(content(.nextReset, accounts, next: Fixtures.now.addingTimeInterval(7200)) == .text("2h"))
    }

    @Test(arguments: [StatusContent.mark, .skyline([Column(level: 0.4)]), .ring(level: 0.4, text: "40%")])
    func imagesFollowTheMenuBarsColour(content: StatusContent) {
        #expect(StatusImage.image(for: content).isTemplate)
        #expect(StatusImage.image(for: content).size.height == 18)
    }
}

struct WordsTests {
    @Test(arguments: [(0.0, 0), (0.2, 1), (49.5, 50), (99.6, 99), (100.0, 100), (104.0, 100), (-3.0, 0)])
    func aPercentageNeverHidesALimit(value: Double, shown: Int) {
        #expect(Words.whole(value) == shown)
    }

    @MainActor
    @Test(arguments: ["limitReached", "tight"])
    func theHeadlineNeverWaitsForAMomentThatIsPast(kind: String) {
        let accounts = Fixtures.typical()
        let model = Fixtures.model(accounts, outlook: Fixtures.outlook(kind, accounts[3], in: 1))
        let detail = Words.headline(model.horizon, now: Fixtures.now.addingTimeInterval(3700)).detail
        #expect(detail.hasPrefix("Reset "))
    }

    @Test func aLineStartsWithACapital() {
        #expect("tomorrow 07:00".sentenceStart == "Tomorrow 07:00")
        #expect("".sentenceStart.isEmpty)
    }

    @MainActor
    @Test func voiceOverSaysABalance() {
        let account = Fixtures.account("grok", title: "Grok", limits: [], balance: BalanceUi(amount: 12, unit: "USD"))
        #expect(AccountWords.spoken(account, used: nil, showsLeft: true).contains("12"))
        #expect(AccountWords.spoken(Fixtures.account("grok", title: "Grok", limits: []), used: nil, showsLeft: true) == "No numbers yet")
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
        #expect(sentence(95) == "Claude is near its limit")
    }

    /// The horizon is only renewed every minute.
    @Test @MainActor func aResetThatPassedIsNotTheNextOne() throws {
        let model = Fixtures.model([Fixtures.account("claude", title: "Claude", limits: [Limit(used: 40, resetsIn: 1)]),
                                    Fixtures.account("grok", title: "Grok", limits: [Limit(used: 40, resetsIn: 5)])])
        #expect(Words.headline(model.horizon, now: Fixtures.now).detail.hasPrefix("Claude resets next"))
        #expect(Words.headline(model.horizon, now: Fixtures.now.addingTimeInterval(3700)).detail.hasPrefix("Grok resets next"))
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
        func forecast(_ used: Double, _ expected: Double, left: Bool = true) -> String? {
            Words.forecast(used: used, expected: expected, resetsAt: reset, showsLeft: left, now: now)
        }
        // Half of the time is gone and 30% is used, so 60% is used at the reset.
        #expect(forecast(30, 50) == "At this pace, \(Words.percent(40)) left at the reset")
        #expect(forecast(30, 50, left: false) == "At this pace, \(Words.percent(60)) used at the reset")
        // 80% took 50 hours, so the rest lasts 12.5 more.
        let limit = Words.around(now.addingTimeInterval(12.5 * 3600), now: now)
        #expect(forecast(80, 50) == "At this pace, at its limit \(limit)")
        #expect(forecast(2, 3) == nil)
        #expect(forecast(100, 50) == nil)
    }

    @Test @MainActor func aLookAheadSaysThatItIsAGuess() {
        let model = Fixtures.model(Fixtures.typical())
        let ahead = Words.headline(ahead: model.project(Fixtures.now.addingTimeInterval(86_400)), now: Fixtures.now)
        #expect(ahead.detail.hasSuffix("at this pace"))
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
        #expect(try destination("headroom://resets") == .panel)
        #expect(try destination("https://example.com/account/abc") == nil)
    }
}
