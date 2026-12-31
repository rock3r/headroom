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
                Text("Version \(version) is ready").alloFont(.headline)
                Button("Update hub", action: onUpdate)
            } footer: {
                Text("The hub does not answer for about a minute. If the new version does not start, the hub goes back to \(state.version).")
                    .alloFont(.footnote)
            }
        case .running:
            Section {
                HubWaitingLine(text: "\(HubUpdateStage(state).progress)")
            } footer: {
                Text("Headroom shows the last numbers until the hub is back.").alloFont(.footnote)
            }
        case let .failed(version, message):
            Section {
                HubWarning(text: "The update did not work")
                Text(message ?? String(localized: "Your hub still runs version \(state.version)."))
                    .alloFont(.subheadline)
                    .foregroundStyle(.secondary)
                    .textSelection(.enabled)
                if offersRetry, version != nil { Button("Try again", action: onUpdate) }
            }
        }
    }
}
