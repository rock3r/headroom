import SwiftUI

/// A stat's section: its title, and its content or why it is empty.
struct StatCard<Content: View>: View {
    let title: LocalizedStringKey
    let empty: LocalizedStringKey?
    var featured = false
    @ViewBuilder let content: Content
    @Environment(\.quotaPalette) private var palette

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: 14) {
                Text(title)
                    .alloFont(.headline)
                    .accessibilityAddTraits(.isHeader)
                if let empty {
                    Text(empty)
                        .foregroundStyle(.secondary)
                } else {
                    content
                }
            }
            .padding(.vertical, 6)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        .listRowBackground(featured ? palette.hero : palette.surface)
    }
}
