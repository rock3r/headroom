import HeadroomKit
import SwiftUI

/// The detail's big ring, as on Android: the main window outside, the session inside, and the big
/// number in the middle.
struct HeroRing: View {
    let account: AccountUi
    let session: WindowUi?
    @Environment(\.quotaPalette) private var palette
    @Environment(\.collapsedAccount) private var origin
    @Environment(\.headroomReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var typeSize
    @Environment(AppModel.self) private var model
    @ScaledMetric(relativeTo: .largeTitle) private var ringSize = 198.0

    // Grow with the type, but leave room for list insets on the narrowest phone.
    private var diameter: Double { min(ringSize, 244) }

    var body: some View {
        if let primary = account.primary {
            VStack(spacing: 12) {
                ZStack {
                    ring(primary, inset: 0, width: 11, color: palette.accent,
                         wavy: primary.needsAttention && !account.signInExpired)
                    if let session {
                        ring(session, inset: 24, width: 8, color: palette.secondaryAccent)
                    }
                    VStack(spacing: 0) {
                        if !typeSize.isAccessibilitySize {
                            ProviderAvatar(provider: model.provider(id: account.providerId), size: 34)
                                .accountDestination(.badge)
                        }
                        Text("\(Int(shown(primary).rounded()))%")
                            .alloFont(.number, size: 46, relativeTo: .largeTitle)
                            .minimumScaleFactor(0.5)
                            .lineLimit(1)
                            .contentTransition(.numericText())
                            .accountDestination(.percent)
                        Text(Texts.quotaLabel(primary.kind, left: model.showsLeft))
                            .alloFont(.caption, weight: 600)
                            .lineLimit(2)
                            .minimumScaleFactor(0.65)
                            .foregroundStyle(.secondary)
                            .multilineTextAlignment(.center)
                            .accountDestination(.caption)
                    }
                    .frame(maxWidth: diameter - 84, maxHeight: diameter - 84)
                }
                .frame(width: diameter, height: diameter)
                if session != nil {
                    HStack(spacing: 16) {
                        legend(Texts.windowKind(primary.kind), color: palette.accent)
                        legend("Session", color: palette.secondaryAccent)
                    }
                    .alloFont(.footnote, weight: 600)
                }
            }
            .frame(maxWidth: .infinity)
            .opacity(account.signInExpired ? 0.55 : 1)
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Texts.percent(primary, left: model.showsLeft))
        }
    }

    private func shown(_ window: WindowUi) -> Double {
        model.showsLeft ? window.leftPercent : window.usedPercent
    }

    private func ring(_ window: WindowUi, inset: Double, width: Double, color: Color, wavy: Bool = false) -> some View {
        let fraction = min(1, max(0, shown(window) / 100))
        let stroke = StrokeStyle(lineWidth: width, lineCap: .round, lineJoin: .round)
        // Leave space for the round caps so the track never shows through the wave.
        let gap = fraction == 0 ? 0 : (width + 4) / (.pi * (diameter - 2 * inset - width))
        return ZStack {
            if let track = Self.track(fraction: fraction, gap: gap) {
                Circle()
                    .trim(from: track.lowerBound, to: track.upperBound)
                    .stroke(color.opacity(0.18), style: stroke)
                    .rotationEffect(.degrees(-90))
                    .padding(wavy ? 3 : 0)
            }
            PolarShape(lobes: 16, depth: wavy ? 0.035 : 0)
                .trim(from: 0, to: fraction)
                .stroke(color, style: stroke)
        }
        .padding(inset + width / 2)
        // The rings pop out and sweep around the arriving number, then tuck away quickly on return.
        .scaleEffect(origin == nil ? 1 : 0.72)
        .rotationEffect(.degrees(origin == nil ? 0 : -50))
        .opacity(origin == nil ? 1 : 0)
        .animation(reduced ? nil : origin == nil ? .spring(duration: 0.62, bounce: 0.4).delay(0.12) : .snappy(duration: 0.2),
                   value: origin == nil)
        .animation(reduced ? nil : .smooth, value: shown(window))
    }

    /// The unfilled part of a ring, or nil when the quota leaves no room for it.
    nonisolated static func track(fraction: Double, gap: Double) -> ClosedRange<Double>? {
        let start = fraction + gap, end = 1 - gap
        // An empty trim with round caps still draws a dot, so leave the track out instead.
        return start < end ? start ... end : nil
    }

    private func legend(_ title: LocalizedStringKey, color: Color) -> some View {
        HStack(spacing: 6) {
            Circle().fill(color).frame(width: 8, height: 8)
            Text(title)
        }
        .foregroundStyle(.secondary)
    }
}
