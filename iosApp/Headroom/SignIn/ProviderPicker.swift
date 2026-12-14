import HeadroomKit
import SwiftUI

/// The providers an account can be added for.
struct ProviderPicker: View {
    let providers: [ProviderUi]
    let badges: Namespace.ID
    let names: Namespace.ID
    let onPick: (ProviderUi) -> Void
    @Environment(\.quotaPalette) private var palette
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        ScrollView {
            Text("Choose a provider")
                .alloFont(.title, weight: 750)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityAddTraits(.isHeader)
                .padding(.bottom, 12)
            LazyVGrid(columns: columns, spacing: 10) {
                ForEach(providers) { provider in
                    Button {
                        onPick(provider)
                    } label: {
                        VStack(spacing: 10) {
                            ProviderAvatar(provider: provider, size: 58)
                                .matchedGeometryEffect(id: provider.id, in: badges)
                            Text(provider.name)
                                .alloFont(.subheadline, weight: 650)
                                .multilineTextAlignment(.center)
                                .lineLimit(typeSize.isAccessibilitySize ? 1...4 : 2...2)
                                .matchedGeometryEffect(id: provider.id, in: names, properties: .position, anchor: .top)
                        }
                        .padding(.vertical, 16)
                        .padding(.horizontal, 6)
                        .frame(maxWidth: .infinity)
                        .background(palette.surface, in: .rect(cornerRadius: 24))
                        .contentShape(.rect(cornerRadius: 24))
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(provider.name)
                }
            }
        }
        .contentMargins(16, for: .scrollContent)
    }

    private var columns: [GridItem] {
        let count = typeSize.isAccessibilitySize ? 1 : (typeSize > .xLarge ? 2 : 3)
        return Array(repeating: GridItem(.flexible(), spacing: 10), count: count)
    }
}
