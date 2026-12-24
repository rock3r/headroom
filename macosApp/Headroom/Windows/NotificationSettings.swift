import AppKit
import HeadroomKit
import SwiftUI

/// Which accounts tell the user when they reset, and whether macOS lets Headroom do so. Nothing here
/// is on while macOS does not.
struct NotificationSettings: View {
    @Environment(AppModel.self) private var model
    @Environment(NotificationPermission.self) private var permission
    @AppStorage(ResetHabits.offersKey) private var offersResets = true

    var body: some View {
        Form {
            permissionCard
            if model.isDemo || model.accounts.isEmpty {
                Section("Reset alerts") {
                    Text("Add an account to hear when it resets.")
                        .foregroundStyle(.quietInk)
                }
            } else {
                Section("Notify me when an account resets") {
                    ForEach(model.accounts) { AlertRow(account: $0) }
                }
            }
            if let settings = model.settings {
                Section {
                    Toggle(isOn: allowed($offersResets)) {
                        Text("Offer a spare reset when a limit runs out")
                        Text("Only when you have one that lets you go on. Headroom asks before it uses it.")
                    }
                    Toggle(isOn: allowed(Binding(
                        get: { settings.resetExpiryReminders },
                        set: { model.headroom.settings.setSwitch(id: "resetExpiryReminders", enabled: $0) }
                    ))) {
                        Text("Remind me before a spare reset expires")
                        Text("About a day before, and at most once a day.")
                    }
                }
                .disabled(!permission.isAllowed)
            }
        }
        .formStyle(.grouped)
        .modifier(FitsWindow(isLong: model.accounts.count > 7))
        .task { await permission.update() }
        // The user can change the permission in System Settings and come back.
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)) { _ in
            Task { await permission.update() }
        }
    }

    @ViewBuilder
    private var permissionCard: some View {
        if permission.isDenied {
            Section {
                LabeledContent {
                    Button("Open System Settings", action: permission.openSettings)
                } label: {
                    Label("Notifications are off for Headroom", systemImage: "bell.slash")
                    Text("Turn them on in System Settings to get the alerts below.")
                }
            }
        } else if permission.canAsk {
            Section {
                LabeledContent {
                    Button("Allow Notifications") { Task { await permission.request() } }
                } label: {
                    Label("Headroom can tell you when a limit resets", systemImage: "bell.badge")
                    Text("macOS asks you to allow it first.")
                }
            }
        }
    }

    /// A choice as it is in force: off until macOS allows notifications.
    private func allowed(_ choice: Binding<Bool>) -> Binding<Bool> {
        Binding(get: { permission.isAllowed && choice.wrappedValue }, set: { choice.wrappedValue = $0 })
    }
}

/// As tall as its content, or scrolling when that is more than a window should be.
private struct FitsWindow: ViewModifier {
    let isLong: Bool

    func body(content: Content) -> some View {
        if isLong {
            content.frame(height: 620)
        } else {
            content.scrollDisabled(true).fixedSize(horizontal: false, vertical: true)
        }
    }
}

/// One switch for all the limits of an account, the same as the bell in its open row.
private struct AlertRow: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model
    @Environment(NotificationPermission.self) private var permission

    var body: some View {
        let isOn = permission.isAllowed && account.canAlert && account.alertsOn
        Toggle(isOn: Binding(get: { isOn }, set: { model.setAlerts(account, enabled: $0) })) {
            HStack(spacing: 10) {
                ProviderBadge(provider: model.provider(id: account.providerId), size: 26)
                VStack(alignment: .leading, spacing: 1) {
                    Text(account.title)
                    if let detail = detail(isOn: isOn) {
                        Text(detail).font(.callout).foregroundStyle(.quietInk)
                    }
                }
            }
        }
        .disabled(!permission.isAllowed || !account.canAlert)
        .accessibilityLabel("Notify me when \(account.title) resets")
    }

    private func detail(isOn: Bool) -> String? {
        if !account.canAlert { return String(localized: "No weekly or monthly limit to tell you about") }
        guard isOn, let next = account.nextAlert(after: .now) else { return nil }
        return String(localized: "Next alert \(Formats.long(next))")
    }
}
