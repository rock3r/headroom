import HeadroomKit
import SwiftUI
import UserNotifications

struct GeneralSettings: View {
    @Environment(AppModel.self) private var model
    @State private var loginItem = LoginItem()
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
                    Picker("Appearance", selection: binding(settings.theme) { api.setTheme(id: $0) }) {
                        Text("System").tag("system")
                        Text("Light").tag("light")
                        Text("Dark").tag("dark")
                    }
                } footer: {
                    footnote(settings.quotaDisplay == "left"
                        ? "Numbers and bars show how much of each limit you have left. Hold Option in the panel to see how much you have used."
                        : "Numbers and bars show how much of each limit you have used. Hold Option in the panel to see how much you have left.")
                }
                Section {
                    openAtLogin
                    Picker("Update", selection: binding(settings.syncFrequency) { api.setSyncFrequency(id: $0) }) {
                        Text("Every 15 minutes").tag("minutes15")
                        Text("Every 30 minutes").tag("minutes30")
                        Text("Every hour").tag("hour1")
                        Text("Every 3 hours").tag("hours3")
                        Text("Every 6 hours").tag("hours6")
                        Divider()
                        Text("Only when I open Headroom").tag("onOpen")
                    }
                } footer: {
                    footnote("Opening the panel always brings the latest numbers.")
                }
                Section {
                    Picker("Use expiring resets", selection: $useBefore) {
                        Text("Never").tag(0)
                        Divider()
                        ForEach(ResetHabits.choices, id: \.self) { Text("\($0) minutes before").tag($0) }
                    }
                    // Headroom tells what it did, so macOS has to let it.
                    .onChange(of: useBefore) { if useBefore > 0 { allowNotifications() } }
                } footer: {
                    footnote(useBefore == 0
                        ? "Headroom can use a reset by itself when it is about to expire, rather than let it go to waste."
                        : "Headroom uses a reset that is about to expire and tells you what you got back. This Mac must be awake then. Claude's resets are still experimental.")
                }
                Section {
                    Toggle(isOn: binding(settings.resetConfetti) { api.setSwitch(id: "resetConfetti", enabled: $0) }) {
                        Text("Reset confetti")
                        Text("Confetti bursts from an account when its limit resets while the panel is open.")
                    }
                    Toggle(isOn: binding(settings.reduceMotion) { api.setReduceMotion(enabled: $0) }) {
                        Text("Reduce motion")
                        Text("Short fades instead of movement, and no confetti. Always on when Reduce Motion is on in System Settings.")
                    }
                }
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
                    .foregroundStyle(.red)
            }
        }
        if loginItem.status == .needsApproval {
            LabeledContent {
                Button("Open Login Items", action: loginItem.openSystemSettings)
            } label: {
                Label("Allow Headroom in System Settings to finish.", systemImage: "exclamationmark.triangle")
                    .foregroundStyle(.secondary)
            }
        }
    }

    private var api: HeadroomSettings { model.headroom.settings }

    private func binding<Value>(_ value: Value, _ set: @escaping @MainActor (Value) -> Void) -> Binding<Value> {
        Binding(get: { value }, set: { set($0) })
    }

    private func allowNotifications() {
        Task { _ = try? await UNUserNotificationCenter.current().requestAuthorization(options: [.alert, .sound, .badge]) }
    }

    private func footnote(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(.secondary)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}
