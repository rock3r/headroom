import HeadroomKit
import SwiftUI

/// What the menu bar item shows, chosen from the real thing rather than from its name.
struct MenuBarSettings: View {
    @AppStorage(StatusStyle.key) private var style = StatusStyle.skyline.rawValue

    var body: some View {
        Form {
            Section {
                ForEach(StatusStyle.allCases) { option in
                    StyleRow(style: option, isSelected: option.rawValue == style) { style = option.rawValue }
                }
            } footer: {
                Text("Hold Command and drag the item to move it along the menu bar.")
                    .font(.callout)
                    .foregroundStyle(.secondary)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .formStyle(.grouped)
        .fixedSize(horizontal: false, vertical: true)
    }
}

private struct StyleRow: View {
    let style: StatusStyle
    let isSelected: Bool
    let onSelect: () -> Void

    var body: some View {
        Button(action: onSelect) {
            HStack(spacing: 14) {
                StatusPreview(style: style)
                VStack(alignment: .leading, spacing: 2) {
                    Text(style.title)
                    Text(style.detail)
                        .font(.callout)
                        .foregroundStyle(.secondary)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 8)
                Image(systemName: isSelected ? "checkmark.circle.fill" : "circle")
                    .font(.title3)
                    .foregroundStyle(isSelected ? AnyShapeStyle(.tint) : AnyShapeStyle(.tertiary))
                    .accessibilityHidden(true)
            }
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .padding(.vertical, 4)
        .accessibilityAddTraits(isSelected ? .isSelected : [])
    }
}

/// The menu bar item in a piece of menu bar, with the user's own accounts when there are any.
private struct StatusPreview: View {
    let style: StatusStyle
    @Environment(AppModel.self) private var model

    var body: some View {
        TimelineView(.everyMinute) { context in
            let content = content(at: context.date)
            HStack(spacing: 4) {
                Image(nsImage: StatusImage.image(for: content))
                    .renderingMode(.template)
                if let text = text(content) {
                    Text(text)
                        .font(.system(size: 12, weight: .medium).monospacedDigit())
                }
            }
        }
        .frame(width: 92, height: 30)
        .background(.quaternary, in: .rect(cornerRadius: 8, style: .continuous))
        .accessibilityHidden(true)
    }

    private func content(at now: Date) -> StatusContent {
        let content = StatusContent(
            style: style, accounts: model.accounts, isDemo: model.isDemo, showsLeft: model.showsLeft,
            nextReset: (model.overview?.nextReset?.resetsAtEpochSeconds).map { Date(epochSeconds: $0) }, now: now
        )
        // Without numbers of the user's own, a sample shows more than Headroom's mark would.
        return content == .mark ? sample : content
    }

    private var sample: StatusContent {
        switch style {
        case .skyline: .skyline([Column(level: 0.62), Column(level: 0.3), Column(level: 0.85)])
        case .tightest: .ring(level: model.showsLeft ? 0.38 : 0.62, text: Words.percent(model.showsLeft ? 38 : 62))
        case .nextReset: .text(Formats.countdown(to: .now + 2 * 86_400 + 4 * 3_600 + 60))
        }
    }

    private func text(_ content: StatusContent) -> String? {
        switch content {
        case let .ring(_, text), let .text(text): text
        default: nil
        }
    }
}
