import HeadroomKit
import SwiftUI

/// The providers an account can be added for.
struct ProviderPicker: View {
    let providers: [ProviderUi]
    let onPick: (ProviderUi) -> Void
    private static let ring = 6.0
    private let columns = Array(repeating: GridItem(.flexible(), spacing: 10), count: 3)

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            VStack(alignment: .leading, spacing: 3) {
                Text("Choose a provider")
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                Text("Headroom reads your limits straight from it. Your sign-in stays on this Mac.")
                    .foregroundStyle(.secondary)
                    .fixedSize(horizontal: false, vertical: true)
            }
            ScrollView {
                LazyVGrid(columns: columns, spacing: 10) {
                    ForEach(providers) { provider in
                        ProviderTile(provider: provider) { onPick(provider) }
                    }
                }
                .padding(.bottom, 20)
                // Room for the focus ring, which the scroll view would cut off.
                .padding(.top, Self.ring)
                .padding(.horizontal, Self.ring)
            }
            .scrollBounceBehavior(.basedOnSize)
            .padding(.top, -Self.ring)
            .padding(.horizontal, -Self.ring)
        }
        .padding([.horizontal, .top], 20)
    }
}

private struct ProviderTile: View {
    let provider: ProviderUi
    let onPick: () -> Void
    @State private var hovered = false

    var body: some View {
        Button(action: onPick) {
            VStack(spacing: 7) {
                ProviderBadge(provider: provider, size: 38)
                VStack(spacing: 1) {
                    Text(provider.name)
                        .fontWeight(.medium)
                        .lineLimit(1)
                        .minimumScaleFactor(0.8)
                    Text(method)
                        .font(.caption)
                        .foregroundStyle(.secondary)
                }
            }
            .padding(.horizontal, 6)
            .frame(maxWidth: .infinity, minHeight: 100)
            .background(.primary.opacity(hovered ? 0.09 : 0.045), in: .rect(cornerRadius: 12, style: .continuous))
            .contentShape(.rect(cornerRadius: 12, style: .continuous))
        }
        .buttonStyle(PressableStyle())
        .onHover { hovered = $0 }
        .animation(Motion.press, value: hovered)
    }

    private var method: LocalizedStringKey {
        switch provider.signIn {
        case "apiKey": "With an API key"
        case "deviceCode": "With a code"
        default: "In your browser"
        }
    }
}
