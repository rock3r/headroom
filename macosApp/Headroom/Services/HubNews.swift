import Foundation
import HeadroomKit
import UserNotifications

/// Tells the user what the hub did with spare resets that were about to expire. The hub numbers its
/// messages, and this Mac remembers the last one that it showed.
@MainActor
final class HubNews {
    typealias Fetch = @MainActor (Int64) async -> HubNoticesUi?
    typealias Post = @MainActor (UNNotificationRequest) -> Void

    private let model: AppModel
    private let defaults: UserDefaults
    private let fetch: Fetch
    private let post: Post
    private var isAsking = false

    init(model: AppModel, defaults: UserDefaults = .standard, fetch: Fetch? = nil, post: Post? = nil) {
        self.model = model
        self.defaults = defaults
        self.fetch = fetch ?? { [headroom = model.headroom] in try? await headroom.hub.notices(after: $0) }
        self.post = post ?? { request in Task { try? await UNUserNotificationCenter.current().add(request) } }
    }

    func start() {
        follow { [weak self] in
            guard let live = self?.model.hubLive else { return }
            Task { await self?.catchUp(to: live) }
        }
    }

    private func catchUp(to live: HubLiveUi) async {
        var live = live
        // A hub that is there can still miss one question.
        while await !look(at: live) {
            try? await Task.sleep(for: .seconds(30))
            guard let now = model.hubLive else { return }
            live = now
        }
    }

    /// False when the hub has news but did not tell them.
    @discardableResult func look(at live: HubLiveUi, now: Date = .now) async -> Bool {
        guard live.isLive, live.hasState, !isAsking else { return true }
        guard let last = lastShown(of: live.hubId), last <= live.lastNotice else {
            // What happened before this Mac joined is no news, and a hub can start to count again.
            remember(live.lastNotice, of: live.hubId)
            return true
        }
        guard last < live.lastNotice else { return true }
        isAsking = true
        let news = await fetch(last)
        isAsking = false
        guard model.hubLive?.hubId == live.hubId else { return true }
        guard let news else { return false }
        // First, so that nothing is told twice.
        remember(max(news.last, live.lastNotice), of: live.hubId)
        if news.isIncomplete { post(ResetNotices.olderNewsIsGone) }
        for notice in news.notices { tell(notice, now: now) }
        // More can have come while the hub answered.
        if let newer = model.hubLive, newer.lastNotice > live.lastNotice { return await look(at: newer, now: now) }
        return true
    }

    /// The panel shows it too, as notifications may be off.
    private func tell(_ notice: HubNoticeUi, now: Date) {
        let result = notice.result
        let isOver = Date(epochSeconds: result.expiresAtEpochSeconds) <= now
        if result.outcome == "success" {
            model.automaticResets[result.accountId] = Date(epochSeconds: notice.atEpochSeconds)
            model.automaticFailures[result.accountId] = nil
        } else if isOver, !notice.isLost, result.outcome != "unconfirmed" {
            // It asks the user to do something, and it is too late for that.
            return
        }
        guard let request = notice.isLost ? ResetNotices.lost(result) : ResetNotices.outcome(result) else { return }
        if result.outcome != "success" { model.automaticFailures[result.accountId] = request.content.title }
        post(request)
    }

    // MARK: The last message

    private func lastShown(of hubId: String) -> Int64? {
        (defaults.dictionary(forKey: Self.key)?[hubId] as? NSNumber)?.int64Value
    }

    /// Only for the hub that this Mac has now.
    private func remember(_ number: Int64, of hubId: String) {
        guard lastShown(of: hubId) != number else { return }
        defaults.set([hubId: NSNumber(value: number)], forKey: Self.key)
    }

    private static let key = "hub.lastNotice"
}
