import HeadroomKit
import SwiftUI

/// One account: what is left of its main limit, and when that comes back. A click shows the rest.
struct AccountRow: View {
    let account: AccountUi
    let focus: FocusState<PanelState.Focus?>.Binding
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model
    @Environment(\.calm) private var calm
    @Environment(\.pasteboard) private var pasteboard
    @State private var isHovered = false

    /// How far the row's surface reaches past its content.
    static let inset = 10.0
    private static let shape = RoundedRectangle(cornerRadius: 12, style: .continuous)

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            Button(action: toggle) {
                AccountSummary(account: account, isOpen: isExpanded)
                    .padding(.horizontal, Self.inset)
                    .padding(.vertical, 8)
                    .contentShape(.rect)
            }
            .buttonStyle(RowStyle())
            // The row around it takes the focus, whatever the user's setting for buttons is.
            .focusable(false)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(account.title)
            .accessibilityValue(Text(verbatim: "\(state.words(account)), \(isExpanded ? String(localized: "open") : String(localized: "closed"))"))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { toggle() }
            .accessibilityAction(named: "Copy", copy)
            .contextMenu {
                if !model.isDemo {
                    Button("Refresh", systemImage: "arrow.clockwise") { model.refresh(accountId: account.id) }
                        .disabled(account.isRefreshing)
                }
                Button("Copy", systemImage: "document.on.document", action: copy)
            }
            .focusable()
            .focused(focus, equals: .account(account.id))
            .overlay(alignment: .topTrailing) {
                // Beside the row's own button, as a button cannot hold another.
                if account.signInExpired {
                    Button(account.usesApiKey ? "Replace Key…" : "Sign In…") { state.actions.signIn(account) }
                        .buttonStyle(CardButtonStyle(isProminent: true))
                        .padding(.trailing, Self.inset)
                        .padding(.top, 6)
                }
            }
            if isExpanded {
                AccountDetails(account: account)
                    .padding(.horizontal, Self.inset)
                    .padding(.bottom, 10)
                    .transition(calm
                        ? .asymmetric(insertion: .opacity.animation(Motion.swap), removal: .identity)
                        : .opacity)
            }
        }
        .background {
            Self.shape
                .fill(.primary.opacity(isExpanded || state.isAtReset(of: account.id) ? 0.07 : isHovered || isPointedAt ? 0.05 : 0))
                // In at once, so nothing trails a pointer that only passes by.
                .animation(isHovered ? nil : Motion.press, value: isHovered)
        }
        .clipShape(Self.shape)
        .overlay {
            if state.showsFocus, state.focus == .account(account.id) {
                Self.shape.strokeBorder(.accentInk, lineWidth: 2).allowsHitTesting(false)
            }
        }
        // The open row stands clear of its neighbours, 2 points from the list and 6 of its own.
        .padding(.vertical, isExpanded ? 6 : 0)
        .geometryGroup()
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

    /// The pointer is on one of the account's resets, on the rail.
    private var isPointedAt: Bool { state.ahead == nil && state.hoveredId == account.id }

    private func copy() { pasteboard.copy(state.sentence(account)) }

    private func toggle() {
        // The keyboard goes on from the row that the pointer was at.
        state.focus = .account(account.id)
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
    let account: AccountUi
    let isOpen: Bool
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.calm) private var calm

    var body: some View {
        HStack(alignment: .top, spacing: 11) {
            ProviderBadge(provider: model.provider(id: account.providerId), size: 30)
            VStack(alignment: .leading, spacing: 5) {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    // The plan shows whole or not at all.
                    ViewThatFits(in: .horizontal) {
                        HStack(alignment: .firstTextBaseline, spacing: 6) {
                            title
                            if let plan = account.plan {
                                Text(plan).font(.system(size: 11)).foregroundStyle(.quietInk)
                            }
                        }
                        title
                    }
                    .lineLimit(1)
                    Image(systemName: "chevron.right")
                        .font(.system(size: 8, weight: .bold))
                        .foregroundStyle(.quietInk)
                        .rotationEffect(.degrees(isOpen ? 90 : 0))
                    Spacer(minLength: 6)
                    // The button to sign in takes its place: the number is an old one.
                    if account.signInExpired { Color.clear.frame(width: 84, height: 1) } else { amount }
                }
                .frame(minHeight: 21)
                if let window = account.primary, !window.isUnlimited {
                    LevelBar(
                        value: state.bar(window, of: account), pace: pace(window), color: color(window),
                        session: second.map { state.bar($0, of: account) }, sessionColor: second.map { isInTrouble($0) ? Ink.alarm(colorScheme) : .primary.opacity(0.6) },
                        isSpent: state.used(window, of: account) >= 100, isSessionOver: second.map { state.isOver($0, of: account) } ?? false,
                        animation: state.barAnimation(calm: calm)
                    )
                    .opacity(account.signInExpired ? 0.45 : 1)
                    .help(barHelp(window))
                }
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    AccountStatus(account: account)
                    Spacer(minLength: 6)
                    if let second, !account.signInExpired {
                        HStack(spacing: 3) {
                            if isInTrouble(second) { TroubleMark(size: 10) }
                            Text(second.kind == "session" ? "Session \(state.amount(second, of: account))" : "Monthly \(state.amount(second, of: account))")
                                .fontWeight(isInTrouble(second) ? .semibold : .regular)
                                .foregroundStyle(isInTrouble(second) ? AnyShapeStyle(Ink.alarm(colorScheme)) : AnyShapeStyle(.quietInk))
                        }
                        .fixedSize()
                        .opacity(state.isOver(second, of: account) ? 0 : 1)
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
                Text("No limit").font(.system(size: 11)).foregroundStyle(.quietInk)
            } else {
                let value = shown(window)
                HStack(alignment: .firstTextBaseline, spacing: 3) {
                    if isInTrouble(window) { TroubleMark(size: 17) }
                    Text(Words.percent(value))
                        .font(.system(size: 17, weight: .semibold, design: .rounded).monospacedDigit())
                        .foregroundStyle(isInTrouble(window) ? AnyShapeStyle(Ink.alarm(colorScheme)) : AnyShapeStyle(.primary))
                        .contentTransition(calm || state.ahead != nil ? .identity : .numericText(value: value))
                        .animation(state.barAnimation(calm: calm), value: Words.whole(value))
                    Text(state.showsLeft ? "left" : "used")
                        .font(.system(size: 11))
                        .foregroundStyle(.quietInk)
                }
                .fixedSize()
            }
        } else if let balance = account.balance {
            Text(Formats.balance(balance.amount, unit: balance.unit))
                .font(.system(size: 17, weight: .semibold, design: .rounded).monospacedDigit())
                .fixedSize()
        }
    }

    /// The limit that shows small under the main one. An open row has it among its details.
    private var second: WindowUi? { isOpen ? nil : account.second }

    private func shown(_ window: WindowUi) -> Double { state.shown(state.used(window, of: account)) }

    private func pace(_ window: WindowUi) -> Double? { state.evenPace(window, of: account).map(state.shown) }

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
        guard state.ahead == nil, let pace = pace(window) else { return nil }
        return state.showsLeft
            ? String(localized: "At an even pace you would have \(Words.percent(pace)) left now")
            : String(localized: "At an even pace you would have used \(Words.percent(pace)) by now")
    }

    private func isInTrouble(_ window: WindowUi) -> Bool { state.isInTrouble(window, of: account) }

    private func color(_ window: WindowUi) -> Color {
        isInTrouble(window) ? Ink.alarm(colorScheme) : ProviderColors(providerId: account.providerId, colorScheme: colorScheme).accent
    }
}

/// Says without a colour that a limit is out, or runs out before its reset, for those who turned on
/// "Differentiate without colour" in System Settings. The red says it to everyone else.
struct TroubleMark: View {
    let size: Double
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.accessibilityDifferentiateWithoutColor) private var needsSign

    var body: some View {
        if needsSign {
            // Text, as the symbol does not stand on the line of the number after it.
            Text(verbatim: "!")
                .font(.system(size: size, weight: .heavy, design: .rounded))
                .foregroundStyle(Ink.alarm(colorScheme))
                .accessibilityHidden(true)
        }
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
                        .foregroundStyle(isSpent ? Color.primary : .quietInk)
                }
                .lineLimit(1)
                .help(date > now ? "\(Formats.long(date)) · \(Formats.countdown(to: date, now: now))" : Formats.long(date))
            }
        } else if let error = account.error {
            Text(Texts.syncError(error)).foregroundStyle(.quietInk).lineLimit(1)
        } else {
            Text(note).foregroundStyle(.quietInk)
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

/// A provider's logo on its colour.
struct ProviderBadge: View {
    let provider: ProviderUi?
    let size: Double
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
            .accessibilityHidden(true)
    }
}
