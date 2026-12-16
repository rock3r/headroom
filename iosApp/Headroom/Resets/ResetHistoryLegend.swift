import SwiftUI

/// What the bars of the reset history mean.
struct ResetHistoryLegend: View {
    let showsLeft: Bool

    var body: some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 10) { entries }
            VStack(alignment: .leading, spacing: 6) { entries }
        }
        .alloFont(.caption)
        .foregroundStyle(.primary)
    }

    @ViewBuilder private var entries: some View {
        entry("Past resets", color: .tint.opacity(0.55))
        entry(showsLeft ? "Ran out" : "Hit the limit", color: .red)
        entry("This window so far", color: .tint)
    }

    private func entry(_ title: LocalizedStringKey, color: some ShapeStyle) -> some View {
        HStack(spacing: 4) {
            Image(systemName: "square.fill")
                .font(.caption2)
                .foregroundStyle(color)
                .accessibilityHidden(true)
            Text(title)
        }
    }
}
