import SwiftUI

/// Every trouble looks the same: a symbol, what it is, where the hub is, and the button that helps.
struct HubTroubleSection: View {
    let trouble: HubTrouble
    var address: String?
    /// While Headroom tries again.
    var isBusy = false
    /// For the actions that this section cannot do by itself.
    var action: (HubAction) -> Void = { _ in }
    @Environment(\.openURL) private var openURL

    var body: some View {
        Section {
            HStack(alignment: .top, spacing: 12) {
                Image(systemName: symbol)
                    .font(.title2)
                    .foregroundStyle(ink)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 6) {
                    Text(trouble.title)
                        .alloFont(.headline)
                        .accessibilityAddTraits(.isHeader)
                    Text(trouble.detail)
                        .alloFont(.subheadline)
                        .foregroundStyle(.secondary)
                    if let address {
                        Text(verbatim: address)
                            .font(.footnote.monospaced())
                            .foregroundStyle(.secondary)
                            .textSelection(.enabled)
                    }
                }
            }
            .padding(.vertical, 4)
            button(trouble.main)
            if let quiet = trouble.quiet { button(quiet) }
        } footer: {
            if isBusy { HubWaitingLine(text: "Asking the hub") }
        }
    }

    private func button(_ action: HubAction) -> some View {
        Button(action.title, role: action == .leave || action == .forget ? .destructive : nil) { perform(action) }
            .disabled(isBusy && action == .tryAgain)
    }

    private func perform(_ action: HubAction) {
        switch action {
        case .openDashboard:
            if let url = address.flatMap(HubTexts.dashboard) { openURL(url) }
        case .openAppSettings:
            if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
        default: self.action(action)
        }
    }

    private var symbol: String {
        if let symbol = trouble.symbol { return symbol }
        return switch trouble.tone {
        case .danger: "exclamationmark.shield.fill"
        case .caution: "exclamationmark.triangle.fill"
        case .neutral: "info.circle"
        }
    }

    private var ink: Color {
        switch trouble.tone {
        case .danger: .red
        case .caution: .orange
        case .neutral: .secondary
        }
    }
}

/// Something is going on, and there is nothing to do but wait.
struct HubWaitingLine: View {
    let text: LocalizedStringKey

    var body: some View {
        HStack(spacing: 10) {
            ProgressView()
            Text(text).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}

/// One line about something that the last step left behind.
struct HubWarning: View {
    let text: LocalizedStringKey

    var body: some View {
        Label {
            Text(text)
        } icon: {
            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
        }
        .alloFont(.subheadline)
    }
}
