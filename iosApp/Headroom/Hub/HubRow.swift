import HeadroomKit
import SwiftUI

/// "Headroom Hub" in Settings, and how the user's hub does.
struct HubRow: View {
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette

    var body: some View {
        HStack(spacing: 12) {
            Image(systemName: "server.rack")
                .foregroundStyle(palette.accent)
                .frame(width: 28)
                .accessibilityHidden(true)
            VStack(alignment: .leading, spacing: 3) {
                Text("Headroom Hub").alloFont(.headline)
                Text(Self.summary(model.hubState))
                    .alloFont(.footnote)
                    .foregroundStyle(.secondary)
            }
            if model.hubNeedsUser {
                Spacer(minLength: 0)
                ActionDot()
            }
        }
        .accessibilityElement(children: .combine)
        .accessibilityValue(model.hubNeedsUser ? Text("Action needed") : Text(verbatim: ""))
    }

    static func summary(_ state: (any HubState)?) -> LocalizedStringKey {
        guard let hub = state as? HubStateConnected else { return "Let a computer of your own look after your accounts" }
        if hub.isBusyUpdating { return "Updating" }
        return switch hub.health {
        case .fine, .unknown: "Connected to \(hub.usedAddress)"
        case .unreachable: "Your hub does not answer"
        default: "Your hub needs your attention"
        }
    }
}
