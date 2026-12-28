import HeadroomKit
import SwiftUI

struct GeneralSettings: View {
    @Environment(AppModel.self) private var model
    @State var loginItem = LoginItem()
    var updates: Updates?
    @Environment(NotificationPermission.self) private var permission
    @AppStorage(ResetHabits.useBeforeKey) private var useBefore = 0

    var body: some View {
        Form {
            if let settings = model.settings {
                Section {
                    Picker("Show quotas as", selection: binding(settings.quotaDisplay) { api.setQuotaDisplay(id: $0) }) {
                        Text("Used").tag("used")
                        Text("Left").tag("left")
                    }
                    .pickerStyle(.segmented)
                } footer: {
                    footnote("Hold Option in the panel to switch.")
                }
                Section {
                    Picker("Appearance", selection: binding(settings.theme) { api.setTheme(id: $0) }) {
                        Text("System").tag("system")
                        Text("Light").tag("light")
                        Text("Dark").tag("dark")
                    }
                    Toggle("Reset confetti", isOn: binding(settings.resetConfetti) { api.setSwitch(id: "resetConfetti", enabled: $0) })
                }
                Section {
                    openAtLogin
                    Picker("Refresh limits", selection: binding(settings.syncFrequency) { api.setSyncFrequency(id: $0) }) {
                        Text("Every 15 minutes").tag("minutes15")
                        Text("Every 30 minutes").tag("minutes30")
                        Text("Every hour").tag("hour1")
                        Text("Every 3 hours").tag("hours3")
                        Text("Every 6 hours").tag("hours6")
                        Divider()
                        Text("Only when I open Headroom").tag("onOpen")
                    }
                } footer: {
                    if model.isHub { footnote("Your hub refreshes the limits, so this is the same for all your devices.") }
                }
                Section {
                    Picker("Use spare resets before they expire", selection: $useBefore) {
                        Text("Never").tag(0)
                        Divider()
                        ForEach(ResetHabits.choices, id: \.self) { Text("\($0) minutes before").tag($0) }
                    }
                    // Headroom tells what it did, so macOS has to let it.
                    .onChange(of: useBefore) { if useBefore > 0 { allowNotifications() } }
                    .disabled(model.isHub)
                } footer: {
                    footnote(model.isHub ? "Headroom cannot use the spare resets of accounts on a hub yet." : useBefore == 0
                        ? "Headroom can use a spare reset by itself when it is about to expire, rather than let it go to waste."
                        : "Headroom uses a spare reset that is about to expire and tells you what you got back. This Mac must be awake then.")
                }
                if let updates { UpdateSettings(updates: updates) }
            }
        }
        .formStyle(.grouped)
        .fixedSize(horizontal: false, vertical: true)
        // The user can change the login item in System Settings and come back.
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)) { _ in
            loginItem.update()
        }
    }

    @ViewBuilder
    private var openAtLogin: some View {
        Toggle(isOn: Binding(get: { loginItem.status != .off }, set: { loginItem.set($0) })) {
            Text("Open at login")
            if loginItem.failed {
                Text("macOS did not accept the change. Try again.")
                    .foregroundStyle(.alarmInk)
            }
        }
        if loginItem.status == .needsApproval {
            LabeledContent {
                Button("Open Login Items", action: loginItem.openSystemSettings)
            } label: {
                Label("Allow Headroom in System Settings to finish.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(.quietInk)
            }
        }
    }

    private var api: HeadroomSettings { model.headroom.settings }

    private func binding<Value>(_ value: Value, _ set: @escaping @MainActor (Value) -> Void) -> Binding<Value> {
        Binding(get: { value }, set: { set($0) })
    }

    private func allowNotifications() {
        Task { await permission.request() }
    }

    private func footnote(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(.quietInk)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// How Headroom gets its new versions.
private struct UpdateSettings: View {
    @Bindable var updates: Updates

    var body: some View {
        Section {
            Toggle("Look for new versions of Headroom", isOn: $updates.checksByItself)
            Toggle("Install new versions automatically", isOn: $updates.installsByItself)
                .disabled(!updates.checksByItself)
            LabeledContent {
                Button("Check Now", action: updates.check)
            } label: {
                Text("Headroom \(Updates.current)")
                if let date = updates.lastChecked {
                    Text("Last checked \(date.formatted(date: .abbreviated, time: .shortened))")
                }
            }
        }
    }
}
