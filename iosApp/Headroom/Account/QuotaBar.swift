import HeadroomKit
import SwiftUI

/// A bar of the share used, or left, with a tick where even pace would be. A window that needs
/// attention gets a wavy bar, as on Android; it stays still when motion is reduced.
struct QuotaBar: View {
    let window: WindowUi
    let color: Color
    var showsLeft = false
    var showsPace = true
    var wavy = false
    /// Waits this long before moving to a new value, so bars can refill one after another.
    var delay = 0.0
    @Environment(\.headroomReduceMotion) private var reduceMotion

    var body: some View {
        let fill = window.needsAttention && !wavy ? Color.red : color
        ZStack {
            LeadingFraction(fraction: 1 - fraction, gap: fraction > 0 ? 4 : 0)
                .fill(fill.opacity(0.18))
                .frame(height: 6)
                .rotationEffect(.degrees(180))
            if wavy {
                TimelineView(.animation(minimumInterval: 1 / 30, paused: reduceMotion)) { context in
                    WavyFraction(
                        fraction: fraction,
                        phase: reduceMotion ? 0 : context.date.timeIntervalSinceReferenceDate * 2
                    )
                    .stroke(fill, style: StrokeStyle(lineWidth: 4.5, lineCap: .round))
                }
            } else {
                LeadingFraction(fraction: fraction)
                    .fill(fill)
                    .frame(height: 6)
            }
            if showsPace, let expected = window.expectedPercent?.doubleValue {
                PaceTick(fraction: (showsLeft ? 100 - expected : expected) / 100)
                    .fill(.primary.opacity(0.8))
            }
        }
        .frame(height: 12)
        .animation(reduceMotion ? nil : .smooth(duration: 0.6).delay(delay), value: fraction)
        .accessibilityHidden(true)
    }

    private var fraction: Double {
        (showsLeft ? window.leftPercent : window.usedPercent) / 100
    }
}
