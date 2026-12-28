import HeadroomKit
import SwiftUI

/// The providers an account can be added for. It is as tall as its tiles need.
struct ProviderPicker: View {
    static let width = 520.0

    let providers: [ProviderUi]
    let cursor: CursorOffer
    /// The user's hub gets the account. It cannot connect Cursor yet.
    let isHub: Bool
    let onPick: (ProviderUi) -> Void
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 10), count: 4)

    var body: some View {
        VStack(alignment: .leading, spacing: 16) {
            VStack(alignment: .leading, spacing: 3) {
                Text("Choose a provider")
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                Text(isHub ? "Your hub keeps the sign-in." : "Your sign-in stays on this Mac.")
                    .foregroundStyle(.quietInk)
            }
            LazyVGrid(columns: columns, spacing: 10) {
                ForEach(providers) { provider in
                    ProviderTile(provider: provider, detail: method(provider)) { onPick(provider) }
                }
                if !isHub {
                    ProviderTile(provider: .cursor, detail: cursor.detail) { onPick(.cursor) }
                        .disabled(cursor != .open)
                }
            }
        }
        .padding(20)
        .frame(width: Self.width)
    }

    private func method(_ provider: ProviderUi) -> LocalizedStringKey {
        // The hub asks xAI for a code, as a server does.
        if isHub, provider.id == "grok" { return "With a code" }
        return switch provider.signIn {
        case "apiKey": "With an API key"
        case "deviceCode": "With a code"
        default: "In your browser"
        }
    }
}

/// Whether Cursor can be connected now. It goes with a Grok account.
enum CursorOffer {
    case open, needsGrok, needsGrokSignIn, connected, included

    var detail: LocalizedStringKey {
        switch self {
        case .open: "In your browser"
        case .needsGrok: "Add Grok first"
        case .needsGrokSignIn: "Sign in to Grok first"
        case .connected: "Connected"
        case .included: "Included in Grok"
        }
    }
}

extension AppModel {
    var cursorOffer: CursorOffer {
        if !accountsWithoutCursor.isEmpty { return .open }
        let grok = isDemo ? [] : accounts.filter { $0.providerId == "grok" }
        if grok.isEmpty { return .needsGrok }
        if grok.contains(where: { $0.cursorPrompt == "notLinked" }) { return .needsGrokSignIn }
        return grok.allSatisfy(\.sharesCursorPool) ? .included : .connected
    }
}

private struct ProviderTile: View {
    let provider: ProviderUi
    let detail: LocalizedStringKey
    let onPick: () -> Void
    @State private var hovered = false
    @Environment(\.isEnabled) private var isEnabled

    private static let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)

    var body: some View {
        Button(action: onPick) {
            VStack(spacing: 7) {
                ProviderBadge(provider: provider, size: 38)
                    .opacity(isEnabled ? 1 : 0.5)
                VStack(spacing: 1) {
                    Text(provider.name)
                        .fontWeight(.medium)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                    Text(detail)
                        .font(.caption)
                        .foregroundStyle(.quietInk)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                }
            }
            .padding(.horizontal, 6)
            .frame(maxWidth: .infinity, minHeight: 100)
            .background(.primary.opacity(hovered && isEnabled ? 0.09 : 0.045), in: Self.shape)
            .contentShape(Self.shape)
            // The system's ring, around the tile rather than its square corners.
            .contentShape(.focusEffect, Self.shape)
        }
        .buttonStyle(PressableStyle())
        .onHover { hovered = $0 }
        .animation(Motion.press, value: hovered)
    }
}
