import Foundation
import HeadroomKit
import Testing
import UserNotifications
@testable import HeadroomApp

/// What the Mac says about the resets that the hub used by itself.
@MainActor
final class HubNewsTests {
    private let model = Fixtures.onHub(Fixtures.typical())
    private let suite = "hub-news-tests-\(UUID().uuidString)"
    private let expiry = Date(timeIntervalSince1970: 1_790_000_000)
    private var answer: HubNoticesUi?
    private var asked: [Int64] = []
    private var said: [UNNotificationRequest] = []

    deinit { UserDefaults().removePersistentDomain(forName: suite) }

    private func news() throws -> HubNews {
        HubNews(
            model: model, defaults: try #require(UserDefaults(suiteName: suite)),
            fetch: { [unowned self] in asked.append($0); return answer }, post: { [unowned self] in said.append($0) }
        )
    }

    private func live(_ last: Int64, hub: String = "hub", isLive: Bool = true) -> HubLiveUi {
        let live = HubLiveUi(
            isLive: isLive, hasState: true, canSignIn: true, canChangeSettings: true, useResetsMinutes: 30,
            hubId: hub, lastNotice: last, unknownAccounts: [], uncheckedAccounts: []
        )
        model.hubLive = live
        return live
    }

    private func notice(_ number: Int64, _ outcome: String, isLost: Bool = false, again: Bool = false) -> HubNoticeUi {
        HubNoticeUi(
            number: number, atEpochSeconds: Int64(expiry.timeIntervalSince1970) - 600, isLost: isLost,
            result: AutoResetUi(
                key: "hub/codex/1", accountId: "codex", accountName: "ChatGPT Codex", outcome: outcome, isTriedAgain: again,
                expiresAtEpochSeconds: Int64(expiry.timeIntervalSince1970), givenBack: []
            )
        )
    }

    private func tell(_ notices: HubNoticeUi..., isIncomplete: Bool = false) {
        answer = HubNoticesUi(notices: notices, last: notices.last?.number ?? 0, isIncomplete: isIncomplete)
    }

    @Test func whatHappenedBeforePairingIsNoNews() async throws {
        let news = try news()
        await news.look(at: live(5))
        await news.look(at: live(5))
        #expect(asked.isEmpty)
        #expect(said.isEmpty)
    }

    @Test func aUsedResetIsToldOnceAlsoAfterARestart() async throws {
        await (try news()).look(at: live(5))
        tell(notice(6, "success"))
        await (try news()).look(at: live(6), now: expiry.addingTimeInterval(3600))
        await (try news()).look(at: live(6))
        #expect(asked == [5])
        #expect(said.count == 1)
        #expect(model.automaticResets["codex"] == expiry.addingTimeInterval(-600))
    }

    @Test func nothingIsLostWhileTheHubIsAway() async throws {
        let news = try news()
        await news.look(at: live(5))
        await news.look(at: live(6, isLive: false))
        #expect(asked.isEmpty)
        await news.look(at: live(6))
        tell(notice(6, "success"))
        await news.look(at: live(6))
        #expect(asked == [5, 5])
        #expect(said.count == 1)
    }

    @Test func aFailureIsShownInThePanelToo() async throws {
        let news = try news()
        await news.look(at: live(5))
        tell(notice(6, "signInAgain", again: true))
        await news.look(at: live(6), now: expiry.addingTimeInterval(-300))
        #expect(said.count == 1)
        #expect(model.automaticFailures["codex"] == said.first?.content.title)
        tell(notice(7, "success"))
        await news.look(at: live(7))
        #expect(model.automaticFailures["codex"] == nil)
    }

    @Test func whatTheUserCannotChangeAnyMoreIsNotAsked() async throws {
        let news = try news()
        await news.look(at: live(5))
        tell(notice(6, "signInAgain", again: true), notice(7, "failed", isLost: true))
        await news.look(at: live(7), now: expiry.addingTimeInterval(60))
        #expect(said.map(\.content.title).filter { $0.contains("expired") }.count == 1)
        #expect(said.count == 1)
    }

    @Test func theUserHearsThatOlderMessagesAreGone() async throws {
        let news = try news()
        await news.look(at: live(5))
        tell(notice(90, "success"), isIncomplete: true)
        await news.look(at: live(90))
        #expect(said.count == 2)
        #expect(said.first?.content.title.contains("gone") == true)
    }

    @Test func anotherHubStartsAnew() async throws {
        let news = try news()
        await news.look(at: live(5))
        await news.look(at: live(9, hub: "other"))
        await news.look(at: live(2, hub: "other"))
        #expect(asked.isEmpty)
    }
}
