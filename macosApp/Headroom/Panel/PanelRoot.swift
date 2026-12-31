import HeadroomKit
import SwiftUI

/// The card, hanging from the top of its clear window, as it opens and closes.
struct PanelRoot: View {
    @Environment(PanelState.self) private var state
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    private var calm: Bool { reduceMotion || Motion.isReduced }

    var body: some View {
        PanelCard()
            .frame(width: PanelController.cardWidth)
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { state.cardHeight = $0 }
            .scaleEffect(state.isShown || calm ? 1 : 0.97, anchor: UnitPoint(x: state.origin, y: 0))
            .opacity(state.isShown ? 1 : 0)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .environment(\.calm, calm)
            .environment(\.showsFocus, state.showsFocus)
            // The app's own ring follows the shape of what it is on, and is there for the keyboard only.
            .focusEffectDisabled()
    }
}

/// Everything on one surface: the state in a sentence, the accounts, and the time rail.
struct PanelCard: View {
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.isRendering) private var isRendering
    @FocusState private var focus: PanelState.Focus?

    static let radius = 22.0
    static let margin = 16.0
    /// How much of the window colour lies on the glass. Without it, small text is hard to read when
    /// a dark window is behind a light panel, or a light one behind a dark panel.
    private static let solidity = 0.7

    var body: some View {
        PanelStack(maxHeight: state.maxHeight) {
            VStack(spacing: 0) {
                PanelHeader()
                if !model.uncheckedAccounts.isEmpty { CheckResetsNotice(count: model.uncheckedAccounts.count) }
            }
            ScrollViewReader { scroll in
                ScrollView {
                    VStack(spacing: 2) {
                        ForEach(model.accounts) { AccountRow(account: $0, focus: $focus) }
                    }
                    .padding(.horizontal, Self.margin - AccountRow.inset)
                    .padding(.vertical, 2)
                }
                .scrollBounceBehavior(.basedOnSize)
                .scrollEdgeEffectStyle(.soft, for: .vertical)
                .onChange(of: state.scrollTarget) { _, target in
                    if let target { scroll.scrollTo(target) }
                }
            }
            VStack(spacing: 0) {
                if let horizon = model.horizon, !horizon.events.isEmpty {
                    TimeRail(horizon: horizon, isFocused: state.showsFocus && state.focus == .rail)
                        .focusable()
                        .focused($focus, equals: .rail)
                        .padding(.horizontal, Self.margin)
                        .padding(.top, 10)
                }
                if let hub = model.hubLive { HubNotice(hub: hub) }
                if model.isDemo { DemoNotice() }
                // Made anew, as its buttons would keep a highlight from when the panel closed.
                PanelFooter().id(state.openings)
            }
            // One thing, that moves as the card grows. Without this, every marker finds its own way.
            .geometryGroup()
        }
        // What moves stays on the card.
        .clipShape(.rect(cornerRadius: Self.radius, style: .continuous))
        .onChange(of: model.updatedAt) { state.numbersChanged() }
        .onChange(of: model.horizon) { state.numbersChanged() }
        .onChange(of: focus) { if focus != state.focus { state.focusMoved(to: focus) } }
        .onChange(of: state.focus) { if focus != state.focus { focus = state.focus } }
        .foregroundStyle(Color.primary, .quietInk, Color.primary.opacity(0.56))
        .background { surface }
        .overlay {
            if contrast == .increased {
                RoundedRectangle(cornerRadius: Self.radius, style: .continuous).strokeBorder(.primary.opacity(0.5))
            }
        }
        .overlayPreferenceValue(RowAnchors.self) { rows in ConfettiLayer(rows: rows) }
    }

    @ViewBuilder private var surface: some View {
        let shape = RoundedRectangle(cornerRadius: Self.radius, style: .continuous)
        if reduceTransparency || isRendering {
            shape.fill(Color(nsColor: .windowBackgroundColor))
                .shadow(color: .black.opacity(0.25), radius: 16, y: 6)
        } else {
            shape.fill(Color(nsColor: .windowBackgroundColor).opacity(Self.solidity)).glassEffect(.regular, in: shape)
        }
    }
}

/// A header, a middle that scrolls once the whole is as tall as it may be, and a bottom.
struct PanelStack: Layout {
    let maxHeight: Double

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache _: inout ()) -> CGSize {
        let width = proposal.width ?? 0
        return CGSize(width: width, height: heights(width: width, subviews: subviews).reduce(0, +))
    }

    func placeSubviews(in bounds: CGRect, proposal _: ProposedViewSize, subviews: Subviews, cache _: inout ()) {
        var y = bounds.minY
        for (subview, height) in zip(subviews, heights(width: bounds.width, subviews: subviews)) {
            subview.place(at: CGPoint(x: bounds.minX, y: y), proposal: ProposedViewSize(width: bounds.width, height: height))
            y += height
        }
    }

    private func heights(width: CGFloat, subviews: Subviews) -> [CGFloat] {
        var heights = subviews.map { $0.sizeThatFits(ProposedViewSize(width: width, height: nil)).height }
        guard heights.count == 3 else { return heights }
        heights[1] = min(heights[1], max(maxHeight - heights[0] - heights[2], 80))
        return heights
    }
}

/// The state of things in a sentence. It never changes height, so nothing below it moves while the
/// rail is dragged.
private struct PanelHeader: View {
    @Environment(PanelState.self) private var state

    var body: some View {
        TimelineView(.everyMinute) { context in
            let headline = state.headline(now: max(context.date, .now))
            VStack(alignment: .leading, spacing: 2) {
                HStack(spacing: 0) {
                    if let name = headline.name {
                        Text(name).lineLimit(1).truncationMode(.middle)
                        Text(verbatim: " \(headline.phrase)").lineLimit(1).fixedSize()
                    } else {
                        Text(headline.phrase).lineLimit(1)
                    }
                }
                .font(.system(size: 20, weight: .semibold))
                .tracking(-0.3)
                ViewThatFits(in: .horizontal) {
                    if let more = headline.more { Text(verbatim: "\(headline.detail) · \(more)") }
                    Text(headline.detail).truncationMode(.tail)
                }
                    .font(.system(size: 12).monospacedDigit())
                    .foregroundStyle(.quietInk)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(headline.sentence)
            .accessibilityAddTraits(.isHeader)
        }
        .padding(.horizontal, PanelCard.margin)
        .padding(.top, 15)
        .padding(.bottom, 8)
    }
}

/// How fresh the numbers are, and the ways out of the panel.
private struct PanelFooter: View {
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model

    var body: some View {
        HStack(spacing: 2) {
            // Samples have nothing to refresh, and their own button to add an account.
            if !model.isDemo {
                RefreshButton(isRefreshing: model.isRefreshing) { model.refresh() }
                if let trouble = model.hubTrouble {
                    VStack(alignment: .leading, spacing: 0) {
                        HubTroubleButton(trouble: trouble)
                        // How old the numbers are matters most when no new ones come.
                        updated.padding(.leading, 6)
                    }
                } else {
                    updated
                }
            }
            Spacer(minLength: 8)
            if let updates = state.updates, let version = updates.waiting {
                UpdateButton(name: "Headroom \(version)") {
                    state.actions.close()
                    updates.check()
                }
            } else if let version = model.newHubVersion {
                UpdateButton(title: "Update Hub", name: "Headroom Hub \(version)", action: state.actions.openHub)
            }
            if !model.isDemo {
                Button("Add account", systemImage: "plus", action: state.actions.addAccount)
                    .help("Add account (⌘N)")
            }
            Button("Settings", systemImage: "gearshape", action: state.actions.openSettings)
                .modifier(ActionBadge(isShown: model.hubNeedsUser))
                .help(model.hubNeedsUser ? "Settings (⌘,): your hub needs you" : "Settings (⌘,)")
        }
        .buttonStyle(IconButtonStyle())
        .labelStyle(.iconOnly)
        .padding(.horizontal, 10)
        .padding(.top, 6)
        .padding(.bottom, 9)
    }

    @ViewBuilder private var updated: some View {
        if !model.accounts.isEmpty {
            TimelineView(.everyMinute) { context in
                Text(Words.updated(model.updatedAt, now: max(context.date, .now)))
                    .font(.system(size: 11).monospacedDigit())
                    .foregroundStyle(.quietInk)
                    .lineLimit(1)
            }
        }
    }
}

/// Offers a new version of Headroom or of the hub.
private struct UpdateButton: View {
    var title: LocalizedStringKey = "Update"
    let name: String
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .lineLimit(1)
                .fixedSize()
                .font(.system(size: 11, weight: .semibold))
                .padding(.horizontal, 9)
                .padding(.vertical, 4)
                .foregroundStyle(.background)
                .background(.primary, in: .capsule)
                .overlay { FocusRing(shape: .capsule) }
        }
        .buttonStyle(PressableStyle())
        .padding(.trailing, 4)
        .help("\(name) is available")
        .accessibilityLabel("Update to \(name)")
    }
}

/// Says that the hub sends nothing now, and leads to what helps.
private struct HubTroubleButton: View {
    let trouble: HubTrouble
    @Environment(PanelState.self) private var state

    var body: some View {
        Button(action: state.actions.openHub) {
            Label(trouble.title, systemImage: "exclamationmark.triangle.fill")
                .labelStyle(.titleAndIcon)
                .font(.system(size: 11, weight: .medium))
                .lineLimit(1)
                .padding(.horizontal, 6)
                .padding(.vertical, 2)
                .contentShape(.rect)
                .overlay { FocusRing(shape: .capsule) }
        }
        .buttonStyle(PressableStyle())
        .foregroundStyle(.alarmInk)
        .help("Open the Hub settings")
    }
}

/// What the rows cannot show: that the hub has no accounts yet, or some that this Headroom does not know.
private struct HubNotice: View {
    let hub: HubLiveUi
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model

    var body: some View {
        if !hub.unknownAccounts.isEmpty {
            Text(Words.unknown(hub.unknownAccounts))
                .font(.system(size: 12))
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
                .padding(.horizontal, PanelCard.margin)
                .padding(.top, 10)
        } else if hub.hasState, model.accounts.isEmpty {
            WideButton(title: hub.canSignIn ? "Add an Account" : "Open Dashboard", action: state.actions.addAccount)
        }
    }
}

/// The user moved accounts to the hub, and has one thing left to do. It leads to the Hub settings.
private struct CheckResetsNotice: View {
    let count: Int
    @Environment(PanelState.self) private var state

    var body: some View {
        HStack(alignment: .center, spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(HubTexts.moved(count)).font(.system(size: 12, weight: .semibold))
                Text(HubTexts.whyCheck(count)).font(.system(size: 11)).foregroundStyle(.quietInk)
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            Button("Check Now", action: state.actions.openHub).buttonStyle(CardButtonStyle()).fixedSize()
        }
        .padding(.horizontal, 12)
        .padding(.vertical, 10)
        .background(.primary.opacity(0.07), in: .rect(cornerRadius: 12, style: .continuous))
        .padding(.horizontal, PanelCard.margin)
        .padding(.bottom, 10)
    }
}

/// Says that the accounts are samples, and how to get real ones.
private struct DemoNotice: View {
    @Environment(PanelState.self) private var state

    var body: some View {
        WideButton(title: "Add Your First Account", action: state.actions.addAccount)
    }
}

/// The one thing to do, as wide as the panel.
private struct WideButton: View {
    let title: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Text(title)
                .font(.system(size: 13, weight: .semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .foregroundStyle(.background)
                .background(.primary, in: .capsule)
                .overlay { FocusRing(shape: .capsule) }
        }
        .buttonStyle(PressableStyle())
        .padding(.horizontal, PanelCard.margin)
        .padding(.top, 12)
    }
}

/// Where each account's bar is, for the confetti to start from.
struct RowAnchors: PreferenceKey {
    static var defaultValue: [String: Anchor<CGPoint>] { [:] }

    static func reduce(value: inout [String: Anchor<CGPoint>], nextValue: () -> [String: Anchor<CGPoint>]) {
        value.merge(nextValue()) { $1 }
    }
}

private struct ConfettiLayer: View {
    let rows: [String: Anchor<CGPoint>]
    @Environment(AppModel.self) private var model
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.calm) private var calm

    var body: some View {
        GeometryReader { proxy in
            if let burst = model.delights.burst, !calm, let row = rows[burst.accountId] {
                let hue = ProviderColors(providerId: model.account(id: burst.accountId)?.providerId ?? "", colorScheme: colorScheme)
                ConfettiView(origin: proxy[row], colors: [hue.accent, hue.container, hue.accent.opacity(0.7), hue.onContainer]) {
                    model.delights.finish(burst)
                }
                .id(burst.id)
            }
        }
    }
}
