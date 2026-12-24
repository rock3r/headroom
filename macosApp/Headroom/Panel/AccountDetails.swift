import HeadroomKit
import SwiftUI

/// The rest of an account: its other limits, its pace, its resets, and what it needs.
struct AccountDetails: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !account.signInExpired, let error = account.error {
                Text(Texts.syncError(error)).foregroundStyle(.secondary).fixedSize(horizontal: false, vertical: true)
            }
            if let primary = account.primary, !primary.isUnlimited, !account.signInExpired {
                PaceLine(account: account, window: primary)
            }
            ForEach(others) { LimitLine(account: account, window: $0) }
            if let balance = account.balance, account.primary != nil {
                HStack {
                    Text("Credit")
                    Spacer()
                    Text(Formats.balance(balance.amount, unit: balance.unit)).foregroundStyle(.secondary)
                }
            }
            if account.cursorPrompt != nil, !account.signInExpired, !model.isDemo { CursorSection(account: account) }
            if account.resets != nil { ResetsSection(account: account) }
        }
        .font(.system(size: 12).monospacedDigit())
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 4)
    }

    private var others: [WindowUi] { account.windows.filter { $0.id != account.primary?.id } }
}

/// How the main limit is going, with its alert.
private struct PaceLine: View {
    let account: AccountUi
    let window: WindowUi
    @Environment(PanelState.self) private var state

    var body: some View {
        HStack(alignment: .firstTextBaseline) {
            VStack(alignment: .leading, spacing: 2) {
                Text(Texts.windowKind(window.kind)).fontWeight(.medium)
                TimelineView(.everyMinute) { context in
                    if let sentence = sentence(now: max(context.date, .now)) {
                        Text(sentence).foregroundStyle(.secondary).font(.system(size: 11).monospacedDigit())
                    }
                }
            }
            Spacer(minLength: 8)
            AlertButton(account: account, window: window)
        }
    }

    private func sentence(now: Date) -> String? {
        guard let expected = window.expectedPercent?.doubleValue, let reset = window.resetsAtEpochSeconds?.int64Value else { return nil }
        return Words.forecast(used: window.usedPercent, expected: expected, resetsAt: Date(epochSeconds: reset),
                              showsLeft: state.showsLeft, now: now)
    }
}

/// One of the account's other limits.
private struct LimitLine: View {
    let account: AccountUi
    let window: WindowUi
    @Environment(PanelState.self) private var state
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.calm) private var calm

    var body: some View {
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(window.label).fontWeight(.medium).lineLimit(1).truncationMode(.middle)
                Spacer(minLength: 6)
                Text(amount).foregroundStyle(window.needsAttention && state.ahead == nil ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary)).fixedSize()
            }
            if !window.isUnlimited, !window.isInformational {
                LevelBar(value: state.bar(window, of: account), color: color, height: 4,
                         isSpent: state.used(window, of: account) >= 100, animation: state.barAnimation(calm: calm))
            }
            if let reset = window.resetsAtEpochSeconds?.int64Value {
                HStack(spacing: 6) {
                    TimelineView(.everyMinute) { context in
                        Text(state.resetSentence(window, of: account, at: Date(epochSeconds: reset), now: max(context.date, .now)))
                    }
                    Spacer(minLength: 6)
                    AlertButton(account: account, window: window)
                }
                .font(.system(size: 11).monospacedDigit())
                .foregroundStyle(.secondary)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var shown: Double { state.shown(state.used(window, of: account)) }

    private var amount: String {
        if window.isUnlimited { return String(localized: "No limit") }
        if let used = window.usedAmount?.doubleValue, let limit = window.limitAmount?.doubleValue, let unit = window.amountUnit {
            return String(localized: "\(Formats.amount(used)) of \(Formats.money(limit, unit: unit))")
        }
        return state.showsLeft ? String(localized: "\(Words.percent(shown)) left") : String(localized: "\(Words.percent(shown)) used")
    }

    private var color: Color {
        window.needsAttention && state.ahead == nil ? .red : ProviderColors(providerId: account.providerId, colorScheme: colorScheme).accent
    }
}

/// Turns the notification for a limit's reset on and off.
private struct AlertButton: View {
    let account: AccountUi
    let window: WindowUi
    @Environment(AppModel.self) private var model
    @Environment(\.calm) private var calm

    var body: some View {
        if window.canAlert, !model.isDemo {
            Button {
                model.headroom.accounts.setAlert(accountId: account.id, windowId: window.id, enabled: !window.alertOn)
            } label: {
                Image(systemName: window.alertOn ? "bell.fill" : "bell")
                    .contentTransition(calm ? .identity : .symbolEffect(.replace))
            }
            .buttonStyle(IconButtonStyle(size: 24, isOn: window.alertOn))
            // A disc of 24 points in a line of text that is shorter.
            .padding(.vertical, -5)
            .help(window.alertOn ? "You get a notification when this limit resets" : "Notify me when this limit resets")
            .accessibilityLabel("Notify me when \(window.label) resets")
            .accessibilityValue(window.alertOn ? Text("On") : Text("Off"))
        }
    }
}
