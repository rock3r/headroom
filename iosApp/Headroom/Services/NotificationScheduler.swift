import Foundation
import HeadroomKit
import UserNotifications

/// Keeps the pending notifications in line with HeadroomKit's plan: an alert when a weekly limit
/// resets, a reminder a day before a reset expires, and a warning when a sign-in expires.
///
/// iOS cannot wake the app at the reset to check that the limit really reset, as Android's alarms
/// do, so the alerts are scheduled for the reset time the provider announced.
@MainActor
final class NotificationScheduler {
    static let signInCategory = "signIn"
    static let apiKeyCategory = "apiKey"
    static let reminderCategory = "reminder"
    static let openAction = "open"
    static let muteAction = "mute"
    static let signInAction = "signIn"

    /// Plans the notifications, from the sign-in warnings and the reminders that already went out.
    typealias Plan = (_ signInNotified: [String], _ reminded: [String]) async throws -> NotificationPlanUi

    private let plan: Plan
    private let center = UNUserNotificationCenter.current()
    private let defaults = UserDefaults.standard

    /// The plan has an alert for each limit, unless `plan` is another one.
    init(headroom: Headroom, plan: Plan? = nil) {
        self.plan = plan ?? { try await headroom.notifications.plan(signInNotified: $0, reminded: $1) }
    }

    func requestAuthorization() async {
        _ = try? await center.requestAuthorization(options: [.alert, .sound, .badge])
    }

    /// The actions of every notification: "Open" and "Mute <account>" on a reset alert, as on
    /// Android. iOS names an action in its category, so each account's alerts get their own.
    private func registerCategories(_ alerts: [ResetAlertUi]) {
        let open = UNNotificationAction(identifier: Self.openAction, title: String(localized: "Open"), options: .foreground)
        var categories: Set<UNNotificationCategory> = [
            UNNotificationCategory(
                identifier: Self.signInCategory,
                actions: [UNNotificationAction(identifier: Self.signInAction, title: String(localized: "Sign in"), options: .foreground)],
                intentIdentifiers: []
            ),
            UNNotificationCategory(
                identifier: Self.apiKeyCategory,
                actions: [UNNotificationAction(identifier: Self.signInAction, title: String(localized: "Replace API key"), options: .foreground)],
                intentIdentifiers: []
            ),
            UNNotificationCategory(identifier: Self.reminderCategory, actions: [open], intentIdentifiers: []),
        ]
        for alert in alerts {
            let mute = UNNotificationAction(identifier: Self.muteAction, title: String(localized: "Mute \(alert.accountName)"))
            categories.insert(UNNotificationCategory(identifier: Self.category(alert), actions: [open, mute], intentIdentifiers: []))
        }
        center.setNotificationCategories(categories)
    }

    private static func category(_ alert: ResetAlertUi) -> String {
        "reset:\(alert.accountId)"
    }

    func reschedule() async {
        let previousSignInNotified = defaults.stringArray(forKey: Keys.signInNotified) ?? []
        guard let plan = try? await plan(previousSignInNotified, defaults.stringArray(forKey: Keys.reminded) ?? []) else { return }

        registerCategories(plan.resetAlerts)
        let wanted = plan.resetAlerts.map(\.id) + plan.reminders.map(\.id)
        let pending = await center.pendingNotificationRequests().map(\.identifier)
        let stale = pending.filter { ($0.hasPrefix("reset:") || $0.hasPrefix("reminder:")) && !wanted.contains($0) }
        center.removePendingNotificationRequests(withIdentifiers: stale)

        for alert in plan.resetAlerts {
            try? await center.add(request(alert))
        }
        let canNotify = await Self.canNotify(center)
        let reminded = await ReminderDelivery.acceptedKeys(
            planned: plan.reminded,
            reminders: plan.reminders.map { .init(id: $0.id, resetKeys: $0.resetKeys) },
            canNotify: canNotify
        ) { id in
            guard let reminder = plan.reminders.first(where: { $0.id == id }) else { return }
            try await self.center.add(self.request(reminder))
        }
        // A warning iOS did not take, say with notifications turned off, is not marked as sent, so
        // the next plan offers it again.
        var unsent: Set<String> = []
        for alert in plan.signInAlerts {
            if canNotify, (try? await center.add(request(alert))) != nil { continue }
            unsent.insert(alert.accountId)
        }
        let cancelled = plan.signInCancels.map { "signIn:\($0)" }
        center.removeDeliveredNotifications(withIdentifiers: cancelled)
        center.removePendingNotificationRequests(withIdentifiers: cancelled)

        defaults.set(
            Self.acceptedSignInKeys(
                planned: plan.signInNotified,
                previous: previousSignInNotified,
                unsentAccountIds: unsent
            ),
            forKey: Keys.signInNotified
        )
        defaults.set(reminded, forKey: Keys.reminded)
    }

    static func acceptedSignInKeys(
        planned: [String], previous: [String] = [], unsentAccountIds: Set<String>
    ) -> [String] {
        guard !unsentAccountIds.isEmpty else { return planned }
        let sent = planned.filter { !unsentAccountIds.contains(accountId(of: $0)) }
        let kept = previous.filter { unsentAccountIds.contains(accountId(of: $0)) }
        return sent + kept
    }

    private static func accountId(of notifiedKey: String) -> String {
        String(notifiedKey.prefix { $0 != ":" })
    }

    private func request(_ alert: ResetAlertUi) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = if alert.session {
            String(localized: "\(alert.accountName) session limit has reset")
        } else if alert.monthly {
            String(localized: "\(alert.accountName) monthly limit has reset")
        } else {
            String(localized: "\(alert.accountName) weekly limit has reset")
        }
        if let next = alert.nextResetAtEpochSeconds?.int64Value {
            let date = Date(epochSeconds: next).formatted(.dateTime.weekday(.wide).hour().minute())
            content.body = String(localized: "You have your full limit again. Next reset \(date).")
        } else {
            content.body = String(localized: "You have your full limit again.")
        }
        content.sound = .default
        content.categoryIdentifier = Self.category(alert)
        content.threadIdentifier = "resets"
        content.userInfo = ["accountId": alert.accountId, "windowId": alert.windowId]
        return UNNotificationRequest(identifier: alert.id, content: content, trigger: trigger(alert.fireAtEpochSeconds))
    }

    private func request(_ reminder: ReminderUi) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        if reminder.resets.count == 1, let reset = reminder.resets.first {
            #if os(macOS)
            content.title = String(localized: "Your \(reset.accountName) spare reset expires \(Self.when(reset.expiresAtEpochSeconds))")
            #else
            content.title = String(localized: "Your \(reset.accountName) reset expires \(Self.when(reset.expiresAtEpochSeconds))")
            #endif
            content.body = String(localized: "Use it before then, or it's lost.")
        } else {
            let count = reminder.resets.count
            #if os(macOS)
            content.title = String(localized: "\(count) spare resets expire soon")
            #else
            content.title = count == 1
                ? String(localized: "1 reset expires soon")
                : String(localized: "\(count) resets expire soon")
            #endif
            content.body = reminder.resets
                .map { String(localized: "\($0.accountName): \(Self.when($0.expiresAtEpochSeconds))") }
                .joined(separator: "\n")
        }
        content.sound = .default
        content.threadIdentifier = "reminders"
        content.categoryIdentifier = Self.reminderCategory
        // A tap opens the account whose reset expires first, at its resets, as on Android.
        if let soonest = reminder.resets.min(by: { $0.expiresAtEpochSeconds < $1.expiresAtEpochSeconds }) {
            content.userInfo = ["accountId": soonest.accountId, "resets": true]
        }
        return UNNotificationRequest(identifier: reminder.id, content: content, trigger: trigger(reminder.fireAtEpochSeconds))
    }

    private func request(_ alert: SignInAlertUi) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        let keyExpired = alert.authReason == "keyExpired"
        let usesApiKey = alert.usesApiKey
        if keyExpired {
            content.title = alert.label.map { String(localized: "\(alert.providerName) API key expired · \($0)") }
                ?? String(localized: "\(alert.providerName) API key expired")
            if let synced = alert.syncedAtEpochSeconds?.int64Value {
                let date = Date(epochSeconds: synced).formatted(date: .abbreviated, time: .shortened)
                content.body = String(localized: "This API key has expired. Create a new key and replace it in Headroom. The numbers you see are from \(date).")
            } else {
                content.body = String(localized: "This API key has expired. Create a new key and replace it in Headroom.")
            }
        } else if usesApiKey {
            content.title = alert.label.map { String(localized: "\(alert.providerName) API key rejected · \($0)") }
                ?? String(localized: "\(alert.providerName) API key rejected")
            if let synced = alert.syncedAtEpochSeconds?.int64Value {
                let date = Date(epochSeconds: synced).formatted(date: .abbreviated, time: .shortened)
                content.body = String(localized: "This API key was rejected. Replace it in Headroom to update this account. The numbers you see are from \(date).")
            } else {
                content.body = String(localized: "This API key was rejected. Replace it in Headroom to update this account.")
            }
        } else {
            content.title = alert.label.map { String(localized: "Sign in to \(alert.providerName) again · \($0)") }
                ?? String(localized: "Sign in to \(alert.providerName) again")
            if let synced = alert.syncedAtEpochSeconds?.int64Value {
                let date = Date(epochSeconds: synced).formatted(date: .abbreviated, time: .shortened)
                content.body = String(localized: "Headroom can't update this account until you sign in. The numbers you see are from \(date).")
            } else {
                content.body = String(localized: "Headroom can't update this account until you sign in.")
            }
        }
        content.sound = .default
        content.categoryIdentifier = (usesApiKey || keyExpired) ? Self.apiKeyCategory : Self.signInCategory
        content.userInfo = ["accountId": alert.accountId, "signIn": true]
        return UNNotificationRequest(identifier: "signIn:\(alert.accountId)", content: content, trigger: nil)
    }

    private func trigger(_ epochSeconds: Int64) -> UNNotificationTrigger {
        let interval = max(Date(epochSeconds: epochSeconds).timeIntervalSinceNow, 1)
        return UNTimeIntervalNotificationTrigger(timeInterval: interval, repeats: false)
    }

    /// Whether the user lets Headroom post notifications.
    private static func canNotify(_ center: UNUserNotificationCenter) async -> Bool {
        switch await center.notificationSettings().authorizationStatus {
        case .authorized, .provisional: true
        #if os(iOS)
        case .ephemeral: true
        #endif
        default: false
        }
    }

    /// "today at 14:00", "tomorrow at 14:00" or "on 3 Oct at 14:00".
    private static func when(_ epochSeconds: Int64) -> String {
        let date = Date(epochSeconds: epochSeconds)
        let time = date.formatted(date: .omitted, time: .shortened)
        let calendar = Calendar.current
        if calendar.isDateInToday(date) { return String(localized: "today at \(time)") }
        if calendar.isDateInTomorrow(date) { return String(localized: "tomorrow at \(time)") }
        return String(localized: "on \(date.formatted(.dateTime.day().month())) at \(time)")
    }

    private enum Keys {
        static let signInNotified = "notifications.signInNotified"
        static let reminded = "notifications.reminded"
    }
}
