import HeadroomKit
import SwiftUI

/// Offers a new version of the hub, and shows how its update goes.
struct HubUpdateSection: View {
    let state: HubStateConnected
    /// Off when another button on the page does the same.
    var offersRetry = true
    let onUpdate: () -> Void

    var body: some View {
        switch HubUpdateStage(state) {
        case .none: EmptyView()
        case let .ready(version):
            Section {
                row("Version \(version) is ready", button: "Update Hub")
            } footer: {
                note("The hub does not answer for about a minute. If the new version does not start, the hub goes back to \(state.version).")
            }
        case .running:
            Section {
                WaitingLine(text: "\(HubUpdateStage(state).progress)")
            } footer: {
                note("Headroom shows the last numbers until the hub is back.")
            }
        case let .failed(version, message):
            Section {
                VStack(alignment: .leading, spacing: 5) {
                    Label("The update did not work", systemImage: "exclamationmark.triangle.fill").foregroundStyle(.alarmInk)
                    if let message { Text(verbatim: message).foregroundStyle(.quietInk).textSelection(.enabled) }
                }
                .fixedSize(horizontal: false, vertical: true)
                if offersRetry, let version { row("Version \(version)", button: "Try Again") }
            }
        }
    }

    private func row(_ title: LocalizedStringKey, button: LocalizedStringKey) -> some View {
        LabeledContent(title) { Button(button, action: onUpdate) }
    }

    private func note(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(.quietInk)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}
