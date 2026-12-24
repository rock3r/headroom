import HeadroomKit
import SwiftUI

/// The card, hanging from the top of its clear window, as it opens and closes.
struct PanelRoot: View {
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion

    var body: some View {
        PanelCard()
            .frame(width: PanelController.cardWidth)
            .onGeometryChange(for: CGFloat.self, of: \.size.height) { state.cardHeight = $0 }
            .scaleEffect(state.isShown || calm ? 1 : 0.97, anchor: UnitPoint(x: state.origin, y: 0))
            .opacity(state.isShown ? 1 : 0)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .environment(\.calm, calm)
    }

    private var calm: Bool { systemReduceMotion || model.settings?.reduceMotion == true }
}

/// Everything on one surface: the state in a sentence, the accounts, and the time rail.
struct PanelCard: View {
    @Environment(PanelState.self) private var state
    @Environment(AppModel.self) private var model
    @Environment(\.accessibilityReduceTransparency) private var reduceTransparency
    @Environment(\.colorSchemeContrast) private var contrast
    @Environment(\.isRendering) private var isRendering

    static let radius = 22.0
    static let margin = 16.0

    var body: some View {
        PanelStack(maxHeight: state.maxHeight) {
            PanelHeader()
            ScrollViewReader { scroll in
                ScrollView {
                    VStack(spacing: 2) {
                        ForEach(model.accounts) { AccountRow(account: $0) }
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
                    TimeRail(horizon: horizon)
                        .padding(.horizontal, Self.margin)
                        .padding(.top, 10)
                }
                if model.isDemo { DemoNotice() }
                // Made anew, as its buttons would keep a highlight from when the panel closed.
                PanelFooter().id(state.openings)
            }
        }
        .onChange(of: model.updatedAt) { state.numbersChanged() }
        // Secondary text here is small, and on glass: a little darker than the system's.
        .foregroundStyle(Color.primary, Color.primary.opacity(0.66), Color.primary.opacity(0.4))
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
            Color.clear.glassEffect(.regular, in: shape)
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
                    .foregroundStyle(.secondary)
                    .lineLimit(1)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .accessibilityElement(children: .combine)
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
                TimelineView(.everyMinute) { context in
                    Text(Words.updated(model.updatedAt, now: max(context.date, .now)))
                        .font(.system(size: 11).monospacedDigit())
                        .foregroundStyle(.secondary)
                }
            }
            Spacer(minLength: 8)
            if !model.isDemo {
                Button("Add account", systemImage: "plus", action: state.actions.addAccount)
                    .help("Add account (⌘N)")
            }
            Button("Settings", systemImage: "gearshape", action: state.actions.openSettings)
                .help("Settings (⌘,)")
        }
        .buttonStyle(IconButtonStyle())
        .labelStyle(.iconOnly)
        .padding(.horizontal, 10)
        .padding(.top, 6)
        .padding(.bottom, 9)
    }
}

/// Turns while the numbers are on their way, and always finishes its turn.
private struct RefreshButton: View {
    let isRefreshing: Bool
    let action: () -> Void
    @State private var turns = 0.0
    @Environment(\.calm) private var calm

    var body: some View {
        Button(action: action) {
            Label("Refresh", systemImage: "arrow.clockwise")
                .rotationEffect(.degrees(turns * 360))
        }
        .disabled(isRefreshing)
        .help("Refresh (⌘R)")
        .task(id: isRefreshing) {
            guard isRefreshing, !calm else { return }
            repeat {
                withAnimation(.linear(duration: 0.8)) { turns += 1 }
                try? await Task.sleep(for: .milliseconds(800))
            } while !Task.isCancelled
        }
    }
}

/// Says that the accounts are samples, and how to get real ones.
private struct DemoNotice: View {
    @Environment(PanelState.self) private var state

    var body: some View {
        Button(action: state.actions.addAccount) {
            Text("Add Your First Account")
                .font(.system(size: 13, weight: .semibold))
                .frame(maxWidth: .infinity)
                .padding(.vertical, 8)
                .foregroundStyle(.background)
                .background(.primary, in: .capsule)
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
