import AppKit
import HeadroomKit
import Observation
import UserNotifications

/// Whether macOS lets Headroom notify, and the ways to change that.
@MainActor
struct NotificationAccess {
    let status: () async -> UNAuthorizationStatus
    let request: () async -> Void
    let openSettings: () -> Void

    static let system = NotificationAccess(
        status: { await UNUserNotificationCenter.current().notificationSettings().authorizationStatus },
        request: { _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) },
        openSettings: {
            let id = Bundle.main.bundleIdentifier ?? ""
            guard let url = URL(string: "x-apple.systempreferences:com.apple.Notifications-Settings.extension?id=\(id)") else { return }
            NSWorkspace.shared.open(url)
        }
    )
}

/// The permission as every bell and switch shows it: nothing says "On" while macOS lets nothing
/// through.
@MainActor
@Observable
final class NotificationPermission {
    /// Nil until macOS has said.
    private(set) var status: UNAuthorizationStatus?
    @ObservationIgnored private let access: NotificationAccess

    init(_ access: NotificationAccess = .system) {
        self.access = access
    }

    var isAllowed: Bool { status == .authorized || status == .provisional }
    var isDenied: Bool { status == .denied }
    /// macOS asks only once.
    var canAsk: Bool { status == .notDetermined }

    func update() async {
        let new = await access.status()
        if new != status { status = new }
    }

    /// Lets macOS ask, if the user has not answered yet.
    func request() async {
        await update()
        guard canAsk else { return }
        await access.request()
        await update()
    }

    func openSettings() { access.openSettings() }
}

extension AccountUi {
    /// Whether it has a limit that can say when it resets.
    var canAlert: Bool { windows.contains(where: \.canAlert) }

    /// The user wants to know about its resets.
    var alertsOn: Bool { windows.contains { $0.canAlert && $0.alertOn } }

    /// When the next of its alerts comes: for a weekly or monthly limit, or a session that ran out.
    func nextAlert(after now: Date) -> Date? {
        windows
            .filter { $0.canAlert || $0.kind == "session" && $0.usedPercent >= 100 && !$0.isUnlimited }
            .compactMap { $0.resetsAtEpochSeconds.map { Date(epochSeconds: $0.int64Value) } }
            .filter { $0 > now }
            .min()
    }
}

extension AppModel {
    func setAlerts(_ account: AccountUi, enabled: Bool) {
        headroom.accounts.setAlerts(accountId: account.id, enabled: enabled)
    }

    /// A click on an account's bell. Until macOS allows notifications it is off, whatever the user
    /// chose before, and the click goes about the permission first.
    func toggleAlerts(_ account: AccountUi, permission: NotificationPermission) {
        if permission.isAllowed {
            setAlerts(account, enabled: !account.alertsOn)
        } else if permission.isDenied {
            permission.openSettings()
        } else {
            setAlerts(account, enabled: true)
            Task { await permission.request() }
        }
    }
}
