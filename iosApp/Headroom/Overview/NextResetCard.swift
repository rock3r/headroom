import HeadroomKit
import SwiftUI

/// The reset that comes next, as the Android card: a big countdown, the account and the day, its
/// alert, and the way to every reset.
struct NextResetCard: View {
    let next: NextResetUi
    /// The demo's alerts are examples: there is nothing to switch.
    let canToggleAlert: Bool
    var showsActions = true
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette
    @Environment(\.headroomReduceMotion) private var reduced
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(spacing: 12) {
                details
                if typeSize <= .xLarge {
                    ResetClock(date: resetsAt)
                }
            }
            // The actions get the card's full width, so the clock never squeezes them.
            if showsActions { actions }
        }
        .padding(.horizontal, 18)
        .padding(.top, 16)
        .padding(.bottom, showsActions ? 10 : 16)
        .foregroundStyle(palette.ink)
        .background(palette.hero)
        .clipShape(.rect(cornerRadius: 30))
    }

    private var details: some View {
        VStack(alignment: .leading, spacing: 4) {
            Text(next.kind == "weekly" ? "Next weekly reset" : "Next reset")
                .alloFont(.subheadline, weight: 700)
            TimelineView(.everyMinute) { context in
                let countdown = Formats.countdown(to: resetsAt, now: context.date)
                Text(countdown)
                    .alloFont(.number, size: 46, relativeTo: .largeTitle)
                    .lineLimit(1)
                    .minimumScaleFactor(0.6)
                    .contentTransition(.numericText(countsDown: true))
                    .animation(reduced ? nil : .snappy, value: countdown)
            }
            Text("\(next.accountTitle) · \(Formats.long(resetsAt))")
                .alloFont(.footnote)
                .fixedSize(horizontal: false, vertical: true)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
    }

    private var actions: some View {
        HStack(spacing: 8) {
            if canToggleAlert {
                Button(action: toggleAlert) {
                    Label(next.alertOn ? "Alert on" : "Alert off",
                          systemImage: next.alertOn ? "bell.fill" : "bell.slash")
                        .labelStyle(.iconOnly)
                        .frame(width: 44, height: 44)
                        .background(palette.accent.opacity(0.14), in: .circle)
                }
            }
            Button(action: openResets) {
                HStack(spacing: 6) {
                    Text("All resets")
                    Image(systemName: "arrow.forward")
                        .accessibilityHidden(true)
                }
                .alloFont(.subheadline, weight: 700)
                .foregroundStyle(palette.contrast)
                .padding(.horizontal, 14)
                .padding(.vertical, 9)
                .background(palette.accent, in: .capsule)
                .frame(minHeight: 44)
                .contentShape(.rect)
            }
        }
        .buttonStyle(.plain)
    }

    private var resetsAt: Date {
        Date(epochSeconds: next.resetsAtEpochSeconds)
    }

    private func toggleAlert() {
        model.headroom.accounts.setAlert(accountId: next.accountId, windowId: next.windowId, enabled: !next.alertOn)
    }

    private func openResets() {
        model.open(.resetsTab)
    }
}
