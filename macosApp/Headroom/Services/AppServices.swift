import Foundation
import HeadroomKit

/// What runs beside the panel: the syncs, the notifications and the sign-in pages.
@MainActor
final class AppServices {
    private let model: AppModel
    private let notifications: NotificationScheduler
    private let permission: NotificationPermission
    private let router: NotificationRouter
    private let scheduler: SyncScheduler
    private let pages: BrowserPages
    private let resets: ResetKeeper
    private let news: HubNews
    private var settling: Task<Void, Never>?

    init(model: AppModel, permission: NotificationPermission, open: @escaping @MainActor @Sendable (AppDelegate.Destination) -> Void) {
        self.model = model
        self.permission = permission
        notifications = NotificationScheduler(headroom: model.headroom) { [headroom = model.headroom] in
            try await headroom.notifications.planByAccount(signInNotified: $0, reminded: $1)
        }
        // Set at launch, so a click on a notification that launched the app is not missed.
        router = NotificationRouter(model: model, open: open)
        router.install()
        scheduler = SyncScheduler(model: model)
        pages = BrowserPages(model: model)
        resets = ResetKeeper(model: model)
        news = HubNews(model: model)
    }

    func start() {
        scheduler.start()
        pages.start()
        resets.start()
        news.start()
        follow { [weak self] in self?.stateChanged() }
    }

    /// Waits for the numbers to settle: a sync changes them several times.
    private func stateChanged() {
        guard let overview = model.overview, model.settings != nil else { return }
        settling?.cancel()
        settling = Task { [notifications, permission, resets, previous = settling] in
            // One at a time: two that overlap could leave a reminder twice, or not at all.
            await previous?.value
            try? await Task.sleep(for: .seconds(1))
            guard !Task.isCancelled else { return }
            if !overview.isDemo {
                // Asked once there is an account to notify about, not over the sample data.
                await permission.request()
            }
            guard !Task.isCancelled else { return }
            await notifications.reschedule()
            await resets.updateOffers()
        }
    }
}
