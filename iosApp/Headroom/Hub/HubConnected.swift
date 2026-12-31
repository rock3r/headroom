import HeadroomKit
import SwiftUI

/// The hub that this device has: whether it is well, and what the user can do with it.
struct HubConnected: View {
    let state: HubStateConnected
    let hub: HeadroomHub
    let obstacle: HubObstacle?
    let ask: (HubQuestion) -> Void
    @State private var takesLink = false
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL

    var body: some View {
        if let notice {
            Section { HubWarning(text: notice) }
        }
        Group {
            if takesLink {
                HubStart(hub: hub) { takesLink = false }
            } else if let trouble, !state.isBusyUpdating {
                HubTroubleSection(trouble: trouble, address: state.address, isBusy: state.isChecking, action: act)
                // The section above has the button to try again, but it cannot say why the last try failed.
                if state.health == .hubtooold, case .failed = HubUpdateStage(state) {
                    HubUpdateSection(state: state, offersRetry: false, onUpdate: hub.startUpdate)
                }
            } else {
                overview
            }
        }
    }

    @ViewBuilder
    private var overview: some View {
        if !model.uncheckedAccounts.isEmpty { HubResetsCheck(accounts: model.uncheckedAccounts) }
        Section {
            HStack {
                Image(systemName: state.health == .fine ? "checkmark.circle.fill" : "circle.dotted")
                    .foregroundStyle(state.health == .fine ? .green : .secondary)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 2) {
                    Text(status)
                    TimelineView(.periodic(from: .now, by: 15)) { context in
                        Text(HubTexts.checked(state.checkedAt.map { Date(epochSeconds: $0.int64Value) }, now: max(context.date, .now)))
                            .alloFont(.footnote)
                            .foregroundStyle(.secondary)
                    }
                }
                .accessibilityElement(children: .combine)
                Spacer()
                if state.isChecking {
                    ProgressView()
                } else {
                    Button("Check now", systemImage: "arrow.clockwise") { hub.check(quietly: false) }
                        .labelStyle(.iconOnly)
                        .buttonStyle(.borderless)
                }
            }
            LabeledContent("Address") { Text(verbatim: state.usedAddress).textSelection(.enabled) }
            if state.outside == nil {
                if let name = state.publicName {
                    LabeledContent("Away from home") { Text(verbatim: name).textSelection(.enabled) }
                } else if state.health == .fine {
                    LabeledContent("Away from home", value: "Not set up")
                }
            }
            LabeledContent("Version") { Text(verbatim: state.version) }
        } footer: {
            Text("Headroom shows the accounts of your hub.").alloFont(.footnote)
        }
        HubUpdateSection(state: state, onUpdate: hub.startUpdate)
        if let move = model.hubMove, !move.waiting.isEmpty {
            HubWaitingAccounts(move: move) { ask(.move) }
        }
        Section {
            if let url = state.dashboard {
                Button("Open dashboard", systemImage: "safari") { openURL(url) }
            }
            Button("Leave hub", systemImage: "rectangle.portrait.and.arrow.right", role: .destructive) { ask(.leave) }
                .tint(.red)
        }
    }

    private var trouble: HubTrouble? {
        .health(state.health, hubVersion: state.version, obstacle: obstacle, newVersion: HubUpdateStage(state).offered)
    }

    private var notice: LocalizedStringKey? {
        switch state.notice {
        case .alreadyconnected: "This device has a hub already. Leave it before you use another link."
        case .updatedidnotbegin: "The hub did not say that it began the update. Try again."
        case .couldnotforget: "Headroom could not remove the hub from this device. Leave again."
        default: nil
        }
    }

    private var status: LocalizedStringKey {
        if state.isBusyUpdating { return "Updating" }
        return state.health == .fine ? "Connected" : "Asking the hub"
    }

    private func act(_ action: HubAction) {
        switch action {
        case .tryAgain: hub.check(quietly: false)
        case .newLink: takesLink = true
        case .leave: ask(.leave)
        // The hub has forgotten this device already, so there is nothing to lose.
        case .forget: hub.leave()
        case .updateHub: hub.startUpdate()
        default: break
        }
    }
}
