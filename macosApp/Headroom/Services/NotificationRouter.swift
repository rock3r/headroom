import AppKit
import UserNotifications

/// Shows Headroom's notifications while the app is in front, and acts on a click: "Mute" turns the
/// limit's alert off, and a click opens the panel at the account, its reset or its sign-in.
final class NotificationRouter: NSObject, UNUserNotificationCenterDelegate, Sendable {
    private let model: AppModel
    private let open: @MainActor @Sendable (AppDelegate.Destination) -> Void

    @MainActor
    init(model: AppModel, open: @escaping @MainActor @Sendable (AppDelegate.Destination) -> Void) {
        self.model = model
        self.open = open
    }

    @MainActor
    func install() {
        UNUserNotificationCenter.current().delegate = self
    }

    func userNotificationCenter(
        _: UNUserNotificationCenter,
        willPresent _: UNNotification
    ) async -> UNNotificationPresentationOptions {
        [.banner, .list, .sound]
    }

    func userNotificationCenter(_: UNUserNotificationCenter, didReceive response: UNNotificationResponse) async {
        let info = response.notification.request.content.userInfo
        guard let accountId = info["accountId"] as? String else { return }
        let windowId = info["windowId"] as? String
        let signIn = info["signIn"] as? Bool ?? false
        let isOffer = info[ResetNotices.offerKey] as? Bool ?? false
        let action = response.actionIdentifier
        await handle(accountId: accountId, windowId: windowId, isOffer: isOffer, signIn: signIn, action: action)
    }

    @MainActor
    private func handle(accountId: String, windowId: String?, isOffer: Bool, signIn: Bool, action: String) async {
        if action == NotificationScheduler.muteAction, let windowId {
            // The handler must stay alive until the preference is stored.
            try? await model.headroom.accounts.setAlertAndWait(accountId: accountId, windowId: windowId, enabled: false)
        } else if action == UNNotificationDismissActionIdentifier {
            return
        } else if isOffer {
            open(.offeredReset(accountId: accountId))
        } else {
            open(signIn ? .signIn(accountId: accountId) : .account(accountId))
        }
    }
}
