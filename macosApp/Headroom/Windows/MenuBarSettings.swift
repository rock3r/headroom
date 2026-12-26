import AppKit
import HeadroomKit
import SwiftUI

/// What the menu bar item shows, chosen from the real thing rather than from its name.
struct MenuBarSettings: View {
    @AppStorage(StatusStyle.key) private var style = StatusStyle.skyline.rawValue
    @AppStorage(StatusStyle.accountKey) private var accountId: String?
    @Environment(AppModel.self) private var model

    var body: some View {
        Form {
            Section {
                RadioGroup(
                    options: StatusStyle.allCases, title: "Menu bar item",
                    selection: Binding(get: { StatusStyle(rawValue: style) ?? .skyline }, set: { style = $0.rawValue })
                ) { StyleLabel(style: $0) }
                if style == StatusStyle.account.rawValue, !model.isDemo, let account = model.menuBarAccount(accountId) {
                    Picker("Account", selection: Binding(get: { account.id }, set: { accountId = $0 })) {
                        ForEach(model.accounts, id: \.id) { Text($0.title).tag($0.id) }
                    }
                }
            } footer: {
                Text("Hold Command and drag the item to move it along the menu bar.")
                    .font(.callout)
                    .foregroundStyle(.quietInk)
                    .frame(maxWidth: .infinity, alignment: .leading)
            }
        }
        .formStyle(.grouped)
        .scrollDisabled(true)
        .fixedSize(horizontal: false, vertical: true)
    }
}

/// Radio buttons with more than a line of text each. SwiftUI's own radio group takes only a line. As
/// there, the group is one stop for the Tab key, and the arrow keys change the choice.
private struct RadioGroup<Option: Identifiable & Hashable, Label: View>: View {
    let options: [Option]
    let title: LocalizedStringKey
    @Binding var selection: Option
    @ViewBuilder let label: (Option) -> Label
    @FocusState private var isFocused: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            ForEach(options) { option in
                let isSelected = option == selection
                HStack(spacing: 12) {
                    RadioMark(isSelected: isSelected)
                        .overlay {
                            if isFocused, isSelected { Circle().strokeBorder(.accentInk, lineWidth: 2).padding(-4) }
                        }
                    label(option)
                    Spacer(minLength: 0)
                }
                .padding(.vertical, 6)
                .contentShape(.rect)
                .onTapGesture { selection = option }
            }
        }
        .focusable()
        .focused($isFocused)
        .focusEffectDisabled()
        .onKeyPress(.downArrow) { move(1) }
        .onKeyPress(.upArrow) { move(-1) }
        // What assistive technology gets: macOS's own radio group.
        .accessibilityRepresentation {
            Picker(title, selection: $selection) {
                ForEach(options) { label($0).accessibilityElement(children: .combine).tag($0) }
            }
            .pickerStyle(.radioGroup)
        }
    }

    private func move(_ step: Int) -> KeyPress.Result {
        let index = (options.firstIndex(of: selection) ?? 0) + step
        if options.indices.contains(index) { selection = options[index] }
        return .handled
    }
}

private struct RadioMark: View {
    let isSelected: Bool

    var body: some View {
        Circle()
            .fill(isSelected ? AnyShapeStyle(.tint) : AnyShapeStyle(.background))
            .overlay { Circle().strokeBorder(isSelected ? AnyShapeStyle(.accentInk) : AnyShapeStyle(.primary.opacity(0.6)), lineWidth: 1) }
            .overlay { if isSelected { Circle().fill(OnAccentInk()).padding(5) } }
            .frame(width: 16, height: 16)
    }
}

private struct StyleLabel: View {
    let style: StatusStyle

    var body: some View {
        HStack(spacing: 14) {
            StatusPreview(style: style)
            VStack(alignment: .leading, spacing: 2) {
                Text(style.title)
                Text(style.detail)
                    .font(.callout)
                    .foregroundStyle(.quietInk)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

/// The menu bar item in a piece of menu bar, with the user's own accounts when there are any.
private struct StatusPreview: View {
    let style: StatusStyle
    @AppStorage(StatusStyle.accountKey) private var accountId: String?
    @Environment(AppModel.self) private var model

    var body: some View {
        TimelineView(.everyMinute) { context in
            let content = content(at: context.date)
            HStack(spacing: 4) {
                Image(nsImage: StatusImage.image(for: content))
                    .renderingMode(.template)
                if case let .account(_, text) = content {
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
        let content = model.statusContent(style, accountId: accountId, showsLeft: model.showsLeft, now: now)
        // Without numbers of the user's own, a sample shows more than Headroom's mark would.
        return content == .mark ? sample : content
    }

    private var sample: StatusContent {
        switch style {
        case .skyline: .skyline([Column(level: 0.62), Column(level: 0.3), Column(level: 0.85)])
        case .tightest: .account(model.provider(id: "claude"), text: Words.percent(model.showsLeft ? 38 : 62))
        case .account: .account(model.provider(id: "claude"), text: Words.percent(model.showsLeft ? 38 : 62))
        case .nextReset: .account(model.provider(id: "codex"), text: Words.brief(until: .now + 2 * 86_400 + 4 * 3_600, now: .now))
        }
    }
}
