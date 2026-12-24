import HeadroomKit
import SwiftUI

/// One account: what is left of its main limit, and when that comes back. A click shows the rest.
struct AccountRow: View {
    let account: AccountUi
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.calm) private var calm
    @State private var isHovered = false

    /// How far the row's highlight reaches past its content.
    static let inset = 10.0

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button(action: toggle) {
                AccountSummary(account: account, chevron: isExpanded ? .open : isHovered ? .closed : .hidden)
                    .padding(.horizontal, Self.inset)
                    .padding(.vertical, 8)
                    .contentShape(.rect)
            }
            .buttonStyle(RowStyle())
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(account.title)
            .accessibilityValue(words)
            .accessibilityHint(isExpanded ? Text("Hides its other limits") : Text("Shows all its limits"))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { toggle() }
            .contextMenu {
                if !model.isDemo {
                    Button("Refresh", systemImage: "arrow.clockwise") { model.refresh(accountId: account.id) }
                        .disabled(account.isRefreshing)
                }
                Button("Copy", systemImage: "document.on.document", action: copy)
            }
            .overlay(alignment: .topTrailing) {
                // Beside the row's own button, as a button cannot hold another.
                if account.signInExpired {
                    Button(account.usesApiKey ? "Replace Key…" : "Sign In…") { state.actions.signIn(account) }
                        .buttonStyle(ChipButtonStyle(isProminent: true))
                        .padding(.trailing, Self.inset)
                        .padding(.top, 9)
                }
            }
            if isExpanded {
                AccountDetails(account: account)
                    .padding(.horizontal, Self.inset)
                    .padding(.bottom, 10)
                    .transition(calm ? .opacity : .opacity.combined(with: .offset(y: -6)))
            }
        }
        .background {
            RoundedRectangle(cornerRadius: 12, style: .continuous)
                .fill(.primary.opacity(isExpanded ? 0.07 : isHovered || state.hoveredId == account.id ? 0.05 : 0))
                .overlay {
                    if state.selectedId == account.id {
                        RoundedRectangle(cornerRadius: 12, style: .continuous).strokeBorder(.tint, lineWidth: 2)
                    }
                }
                // In at once, so nothing trails a pointer that only passes by.
                .animation(isHovered ? nil : Motion.press, value: isHovered)
        }
        .clipShape(.rect(cornerRadius: 12, style: .continuous))
        .opacity(state.spotlight?.contains(account.id) == false ? 0.45 : 1)
        .animation(Motion.press, value: state.spotlight)
        .anchorPreference(key: RowAnchors.self, value: .top) { [account.id: $0] }
        .onHover { isHovered = $0 }
        // A window that goes away says nothing to the views the pointer was on.
        .onChange(of: state.isShown) { if !state.isShown { isHovered = false } }
        .task(id: isHovered) {
            // Only a pointer that rests here speaks to the rail, or it would flicker on the way past.
            guard isHovered else {
                if state.hoveredId == account.id { state.hoveredId = nil }
                return
            }
            try? await Task.sleep(for: .milliseconds(120))
            if !Task.isCancelled { state.hoveredId = account.id }
        }
    }

    private var isExpanded: Bool { state.isExpanded(account.id) }

    private var words: String {
        AccountWords.spoken(account, used: account.primary.map { state.used($0, of: account) }, showsLeft: state.showsLeft)
    }

    /// "Claude: 38% left, resets Mon 08:19", as the row says it now.
    private func copy() {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString("\(account.title): \(words)", forType: .string)
    }

    private func toggle() {
        withAnimation(Motion.expand.unless(calm)) { state.toggle(account.id) }
    }
}

/// A row does not move under the pointer, as nothing wide does on the Mac. It darkens.
private struct RowStyle: ButtonStyle {
    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .background(Color.primary.opacity(configuration.isPressed ? 0.05 : 0))
    }
}

/// The part of the row that always shows.
private struct AccountSummary: View {
    enum Chevron { case hidden, closed, open }

    let account: AccountUi
    let chevron: Chevron
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.calm) private var calm

    var body: some View {
        HStack(alignment: .top, spacing: 11) {
            ProviderBadge(provider: model.provider(id: account.providerId), size: 30, resets: Int(account.resets?.availableNow ?? 0))
            VStack(alignment: .leading, spacing: 5) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    // The plan shows whole or not at all.
                    ViewThatFits(in: .horizontal) {
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            title
                            if let plan = account.plan {
                                Text(plan).font(.system(size: 11)).foregroundStyle(.secondary)
                            }
                        }
                        title
                    }
                    .lineLimit(1)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 8, weight: .bold))
                        .foregroundStyle(.secondary)
                        .rotationEffect(.degrees(chevron == .open ? 90 : 0))
                        .opacity(chevron == .hidden ? 0 : 1)
                        .animation(Motion.press.unless(calm), value: chevron == .open)
                    Spacer(minLength: 6)
                    // The button to sign in takes its place: the number is an old one.
                    if account.signInExpired { Color.clear.frame(width: 84, height: 1) } else { amount }
                }
                .frame(minHeight: 21)
                if let window = account.primary, !window.isUnlimited {
                    LevelBar(
                        value: state.bar(window, of: account), pace: pace(window), color: color(window),
                        session: second.map { state.bar($0, of: account) }, sessionColor: second.map { isUrgent($0) ? .red : .primary.opacity(0.45) },
                        isSpent: state.used(window, of: account) >= 100, animation: state.barAnimation(calm: calm)
                    )
                    .opacity(account.signInExpired ? 0.45 : 1)
                    .help(barHelp(window))
                }
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    AccountStatus(account: account)
                    Spacer(minLength: 6)
                    if let second, !account.signInExpired {
                        HStack(spacing: 4) {
                            if isUrgent(second) { Circle().fill(.red).frame(width: 6, height: 6) }
                            Text(second.kind == "session" ? "Session \(Words.percent(shown(second)))" : "Monthly \(Words.percent(shown(second)))")
                                .fontWeight(isUrgent(second) ? .semibold : .regular)
                                .foregroundStyle(isUrgent(second) ? .primary : .secondary)
                        }
                        .fixedSize()
                    }
                }
                .font(.system(size: 11).monospacedDigit())
            }
        }
    }

    private var title: some View {
        Text(account.title)
            .font(.system(size: 13, weight: .semibold))
            .truncationMode(.middle)
    }

    @ViewBuilder private var amount: some View {
        if let window = account.primary {
            if window.isUnlimited {
                Text("No limit").font(.system(size: 11)).foregroundStyle(.secondary)
            } else {
                let value = shown(window)
                HStack(alignment: .firstTextBaseline, spacing: 3) {
                    Text(Words.percent(value))
                        .font(.system(size: 17, weight: .semibold, design: .rounded).monospacedDigit())
                        .foregroundStyle(isUrgent(window) ? AnyShapeStyle(.red) : AnyShapeStyle(.primary))
                        .contentTransition(calm || state.ahead != nil ? .identity : .numericText(value: value))
                        .animation(state.barAnimation(calm: calm), value: Words.whole(value))
                    Text(state.showsLeft ? "left" : "used")
                        .font(.system(size: 11))
                        .foregroundStyle(.secondary)
                }
                .fixedSize()
            }
        } else if let balance = account.balance {
            Text(Formats.balance(balance.amount, unit: balance.unit))
                .font(.system(size: 17, weight: .semibold, design: .rounded).monospacedDigit())
                .fixedSize()
        }
    }

    /// The session limit, or else the monthly one, when it is not the main one. An open row has it among its details.
    private var second: WindowUi? {
        guard chevron != .open else { return nil }
        let session = account.windows.first { $0.kind == "session" && $0.id != account.primary?.id && !$0.isUnlimited && !$0.isInformational }
        return session ?? account.monthly
    }

    private func shown(_ window: WindowUi) -> Double { state.shown(state.used(window, of: account)) }

    /// The even pace of now says nothing about another moment.
    private func pace(_ window: WindowUi) -> Double? {
        guard state.ahead == nil, let expected = window.expectedPercent?.doubleValue else { return nil }
        return state.shown(expected)
    }

    /// What the marks on the bar mean.
    private func barHelp(_ window: WindowUi) -> String {
        [changeHelp(window), paceHelp(window)].compactMap(\.self).joined(separator: "\n")
    }

    private func changeHelp(_ window: WindowUi) -> String? {
        guard state.ahead == nil, let before = state.bar(window, of: account).ghost,
              Words.whole(before) != Words.whole(shown(window)) else { return nil }
        return state.showsLeft
            ? String(localized: "\(Words.percent(before)) left when you last looked")
            : String(localized: "\(Words.percent(before)) used when you last looked")
    }

    private func paceHelp(_ window: WindowUi) -> String? {
        guard let pace = pace(window) else { return nil }
        return state.showsLeft
            ? String(localized: "At an even pace you would have \(Words.percent(pace)) left now")
            : String(localized: "At an even pace you would have used \(Words.percent(pace)) by now")
    }

    private func isUrgent(_ window: WindowUi) -> Bool {
        state.needsAttention(window, of: account)
    }

    private func color(_ window: WindowUi) -> Color {
        isUrgent(window) ? .red : ProviderColors(providerId: account.providerId, colorScheme: colorScheme).accent
    }
}

/// The line under the bar: when the limit is back, or what is wrong.
private struct AccountStatus: View {
    let account: AccountUi
    @Environment(PanelState.self) private var state

    var body: some View {
        if account.signInExpired {
            Label {
                Text(account.usesApiKey ? "The API key no longer works" : "Signed out, so these are old numbers")
            } icon: {
                Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
            }
            .labelStyle(TightLabelStyle())
            .lineLimit(1)
        } else if let window = account.primary, let reset = window.resetsAtEpochSeconds?.int64Value {
            TimelineView(.everyMinute) { context in
                let now = max(context.date, .now)
                let date = Date(epochSeconds: reset)
                HStack(spacing: 4) {
                    if account.error != nil {
                        Image(systemName: "wifi.exclamationmark").foregroundStyle(.orange)
                    }
                    let isSpent = state.used(window, of: account) >= 100
                    Text(state.resetSentence(window, of: account, at: date, now: now))
                        .fontWeight(isSpent ? .medium : .regular)
                        .foregroundStyle(isSpent ? .primary : .secondary)
                }
                .lineLimit(1)
                .help(date > now ? "\(Formats.long(date)) · \(Formats.countdown(to: date, now: now))" : Formats.long(date))
            }
        } else if let error = account.error {
            Text(Texts.syncError(error)).foregroundStyle(.secondary).lineLimit(1)
        } else {
            Text(note).foregroundStyle(.secondary)
        }
    }
}

extension AccountStatus {
    /// What there is to say without a reset to wait for.
    private var note: LocalizedStringKey {
        guard let window = account.primary else { return account.balance == nil ? "No numbers yet" : "Balance" }
        if window.isUnlimited { return "Nothing to run out of" }
        return window.usedPercent > 0 ? "No reset time given" : "Nothing used yet"
    }
}

private struct TightLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 4) {
            configuration.icon
            configuration.title
        }
    }
}

/// A provider's logo on its colour, with the number of resets the user can use now.
struct ProviderBadge: View {
    let provider: ProviderUi?
    let size: Double
    var resets = 0
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let colors = ProviderColors(providerId: provider?.id ?? "", colorScheme: colorScheme)
        RoundedRectangle(cornerRadius: size * 0.3, style: .continuous)
            .fill(colors.container)
            .overlay {
                if let provider {
                    ProviderLogo(provider: provider).fill(colors.onContainer).padding(size * 0.2)
                }
            }
            .frame(width: size, height: size)
            .overlay(alignment: .topTrailing) {
                if resets > 0 {
                    Text(verbatim: "\(resets)")
                        .font(.system(size: 9.5, weight: .bold, design: .rounded))
                        .foregroundStyle(.background)
                        .padding(.horizontal, 4)
                        .frame(minWidth: 15, minHeight: 15)
                        .background(.primary, in: .capsule)
                        .offset(x: 5, y: -5)
                }
            }
            .accessibilityHidden(true)
    }
}

enum AccountWords {
    /// What VoiceOver says of a row: "38 percent left, resets Tue 07:00".
    static func spoken(_ account: AccountUi, used: Double?, showsLeft: Bool) -> String {
        if account.signInExpired { return String(localized: "Sign in again to update") }
        guard let window = account.primary, let used else {
            return account.balance.map { Formats.balance($0.amount, unit: $0.unit) } ?? String(localized: "No numbers yet")
        }
        if window.isUnlimited { return String(localized: "No limit") }
        var parts = [showsLeft
            ? String(localized: "\(Words.percent(100 - used)) left")
            : String(localized: "\(Words.percent(used)) used")]
        if let reset = window.resetsAtEpochSeconds?.int64Value {
            parts.append(String(localized: "resets \(Words.moment(Date(epochSeconds: reset)))"))
        }
        if let resets = account.resets, resets.availableNow > 0 {
            parts.append(Formats.inflected("^[\(Int(resets.availableNow)) reset](inflect: true) to use"))
        }
        return parts.joined(separator: ", ")
    }
}
