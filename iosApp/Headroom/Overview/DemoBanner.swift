import SwiftUI

/// Shown while no account is signed in and the overview shows example numbers.
struct DemoBanner: View {
    let onAdd: () -> Void
    @Environment(\.quotaPalette) private var palette
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let layout = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading, spacing: 4))
            : AnyLayout(HStackLayout(spacing: 8))
        layout {
            Label("Demo data", systemImage: "sparkles")
                .alloFont(.subheadline, weight: 700)
                .frame(maxWidth: .infinity, alignment: .leading)
                .accessibilityIdentifier("demo-data-banner")
            Button(action: onAdd) {
                Label("Add account", systemImage: "plus")
                    .alloFont(.footnote, weight: 700)
                    .padding(.horizontal, 12)
                    .padding(.vertical, 8)
                    .background(palette.onHighlight.opacity(0.09), in: .capsule)
                    .frame(minHeight: 44)
                    .contentShape(.rect)
            }
            .accessibilityIdentifier("demo-add-account")
            .buttonStyle(.plain)
        }
        .foregroundStyle(palette.onHighlight)
        .padding(.leading, 18)
        .padding(.trailing, 10)
        .padding(.vertical, typeSize.isAccessibilitySize ? 12 : 4)
        .background(palette.highlight, in: .rect(cornerRadius: 20))
    }
}
