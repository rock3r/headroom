import HeadroomKit
import SwiftUI

/// The rest of an account: its other limits, its pace, its resets, and what it needs.
struct AccountDetails: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            if !account.signInExpired, let error = account.error {
                Text(Texts.syncError(error)).foregroundStyle(.quietInk).fixedSize(horizontal: false, vertical: true)
            }
            if let primary = account.primary, !primary.isUnlimited, !account.signInExpired {
                PaceLine(account: account, window: primary)
            }
            if let primary = account.primary, account.sharesCursorPool, !account.signInExpired { SharedLimitLine(window: primary) }
            ForEach(others) { LimitLine(account: account, window: $0) }
            if let balance = account.balance, account.primary != nil {
                HStack {
                    Text("Credit")
                    Spacer()
                    Text(Formats.balance(balance.amount, unit: balance.unit)).foregroundStyle(.quietInk)
                }
                .padding(.trailing, bellLine == .last ? AccountBell.size : 0)
            }
            if account.cursorPrompt == "readFailed", !account.signInExpired, !model.isDemo { CursorNotice(account: account) }
            if account.resets != nil { ResetsSection(account: account) }
        }
        .font(.system(size: 12).monospacedDigit())
        .frame(maxWidth: .infinity, alignment: .leading)
        .padding(.top, 4)
        // At the end of the last line. A line of text is shorter than the button.
        .overlay(alignment: .bottomTrailing) {
            if bellLine == .last { AccountBell(account: account).offset(y: 6) }
        }
    }

    private enum BellLine { case last, buttons, none }

    /// The bell shares the line of the buttons for resets, when there are any.
    private var bellLine: BellLine {
        if model.resetAccountId == account.id { return .none }
        return model.resetButtons(account).isEmpty ? .last : .buttons
    }

    private var others: [WindowUi] { account.windows.filter { $0.id != account.primary?.id } }
}

/// How the main limit is going.
private struct PaceLine: View {
    let account: AccountUi
    let window: WindowUi
    @Environment(PanelState.self) private var state

    var body: some View {
        TimelineView(.everyMinute) { context in
            // Without a forecast there is nothing here that the row does not say.
            if let sentence = state.forecast(window, of: account, now: max(context.date, .now)) {
                VStack(alignment: .leading, spacing: 2) {
                    Text(Texts.windowKind(window.kind)).fontWeight(.medium)
                    Text(sentence).foregroundStyle(.quietInk).font(.system(size: 11).monospacedDigit())
                }
            }
        }
        .accessibilityElement(children: .combine)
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
        let isOver = state.isOver(window, of: account)
        VStack(alignment: .leading, spacing: 4) {
            HStack(alignment: .firstTextBaseline, spacing: 3) {
                Text(window.label).fontWeight(.medium).lineLimit(1).truncationMode(.middle)
                Spacer(minLength: 6)
                if !isOver {
                    if isInTrouble { TroubleMark(size: 11) }
                    Text(amount).foregroundStyle(isInTrouble ? AnyShapeStyle(Ink.alarm(colorScheme)) : AnyShapeStyle(.quietInk)).fixedSize()
                }
            }
            if !window.isUnlimited, !window.isInformational {
                LevelBar(value: state.bar(window, of: account), color: color, height: 4,
                         isSpent: state.used(window, of: account) >= 100, animation: state.barAnimation(calm: calm))
                    .opacity(isOver ? 0 : 1)
            }
            if let reset = window.resetsAtEpochSeconds?.int64Value {
                TimelineView(.everyMinute) { context in
                    Text(state.resetSentence(window, of: account, at: Date(epochSeconds: reset), now: max(context.date, .now)))
                }
                .font(.system(size: 11).monospacedDigit())
                .foregroundStyle(.quietInk)
            }
        }
        .accessibilityElement(children: .combine)
    }

    private var isInTrouble: Bool { state.isInTrouble(window, of: account) }

    private var amount: String {
        if window.isUnlimited { return String(localized: "No limit") }
        // The amounts are of now, and only the share can be worked out for another moment.
        if state.ahead == nil, let used = window.usedAmount?.doubleValue, let limit = window.limitAmount?.doubleValue, let unit = window.amountUnit {
            return String(localized: "\(Formats.amount(used)) of \(Formats.money(limit, unit: unit))")
        }
        return state.amount(window, of: account)
    }

    private var color: Color {
        isInTrouble ? Ink.alarm(colorScheme) : ProviderColors(providerId: account.providerId, colorScheme: colorScheme).accent
    }
}

/// Turns the notifications for an account's resets on and off, all of them with one bell.
struct AccountBell: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model
    @Environment(NotificationPermission.self) private var permission
    @Environment(\.calm) private var calm

    static let size = 26.0

    var body: some View {
        if account.canAlert, !model.isDemo, !account.signInExpired {
            let isOn = permission.isAllowed && account.alertsOn
            Button { model.toggleAlerts(account, permission: permission) } label: {
                Image(systemName: isOn ? "bell.fill" : "bell")
                    .contentTransition(calm ? .identity : .symbolEffect(.replace))
            }
            .buttonStyle(IconButtonStyle(size: Self.size, isOn: isOn))
            .help(help(isOn: isOn))
            .accessibilityLabel("Notify me when \(account.title) resets")
            .accessibilityValue(isOn ? Text("On") : Text("Off"))
        }
    }

    private func help(isOn: Bool) -> LocalizedStringKey {
        if permission.isDenied { return "Notifications are off for Headroom in System Settings" }
        return isOn ? "You get a notification when \(account.title) resets" : "Notify me when \(account.title) resets"
    }
}
