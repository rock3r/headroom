import HeadroomKit
import SwiftUI
import UserNotifications

/// Which limits tell the user when they reset, and whether macOS lets Headroom do so.
struct NotificationSettings: View {
    @Environment(AppModel.self) private var model
    @State private var access: UNAuthorizationStatus?
    @AppStorage(ResetHabits.offersKey) private var offersResets = true

    var body: some View {
        Form {
            permission
            if let settings = model.settings {
                Section {
                    Toggle(isOn: $offersResets) {
                        Text("Offer a reset when a limit runs out")
                        Text("Only when you have a reset that lets you go on. Headroom asks before it uses it.")
                    }
                    Toggle(isOn: Binding(
                        get: { settings.resetExpiryReminders },
                        set: { model.headroom.settings.setSwitch(id: "resetExpiryReminders", enabled: $0) }
                    )) {
                        Text("Remind me before a reset expires")
                        Text("A notification about a day before a reset you can use expires. At most one a day, for every reset that expires soon.")
                    }
                }
            }
            if model.isDemo || model.accounts.isEmpty {
                Section("Reset alerts") {
                    Text("Add an account to choose which of its limits tell you when they reset.")
                        .foregroundStyle(.secondary)
                }
            } else {
                ForEach(model.accounts) { account in
                    AlertsSection(account: account)
                }
            }
        }
        .formStyle(.grouped)
        .frame(height: 480)
        .task { await updateAccess() }
        // The user can change the permission in System Settings and come back.
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)) { _ in
            Task { await updateAccess() }
        }
    }

    @ViewBuilder
    private var permission: some View {
        switch access {
        case .denied:
            Section {
                LabeledContent {
                    Button("Open System Settings", action: openSystemSettings)
                } label: {
                    Label("Notifications are off for Headroom", systemImage: "bell.slash")
                    Text("Turn them on in System Settings to get the alerts below.")
                }
            }
        case .notDetermined:
            Section {
                LabeledContent {
                    Button("Allow Notifications", action: allow)
                } label: {
                    Label("Headroom can tell you when a limit resets", systemImage: "bell.badge")
                    Text("macOS asks you to allow it first.")
                }
            }
        default:
            EmptyView()
        }
    }

    private func updateAccess() async {
        access = await UNUserNotificationCenter.current().notificationSettings().authorizationStatus
    }

    private func allow() {
        Task {
            _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge])
            await updateAccess()
        }
    }

    private func openSystemSettings() {
        let id = Bundle.main.bundleIdentifier ?? ""
        guard let url = URL(string: "x-apple.systempreferences:com.apple.Notifications-Settings.extension?id=\(id)") else { return }
        NSWorkspace.shared.open(url)
    }
}

/// A switch per limit of one account that can send an alert when it resets.
private struct AlertsSection: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model

    var body: some View {
        let windows = account.windows.filter(\.canAlert)
        Section {
            if windows.isEmpty {
                Text("This account has no weekly or monthly limits to alert on.")
                    .foregroundStyle(.secondary)
            }
            ForEach(windows) { window in
                Toggle(isOn: Binding(
                    get: { window.alertOn },
                    set: { model.headroom.accounts.setAlert(accountId: account.id, windowId: window.id, enabled: $0) }
                )) {
                    Text("Alert when \(window.label) resets")
                    Text(subtitle(window))
                }
            }
        } header: {
            HStack(spacing: 8) {
                ProviderBadge(provider: model.provider(id: account.providerId), size: 20)
                Text(account.title)
            }
        }
    }

    private func subtitle(_ window: WindowUi) -> String {
        if window.alertOn, let resetsAt = window.resetsAtEpochSeconds?.int64Value {
            return String(localized: "Next alert \(Formats.long(Date(epochSeconds: resetsAt)))")
        }
        return window.alertOn ? String(localized: "On") : String(localized: "Off")
    }
}
