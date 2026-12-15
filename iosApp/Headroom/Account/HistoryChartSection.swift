import HeadroomKit
import SwiftUI

/// The detail screen's usage history: every weekly and monthly limit on one chart, each one
/// toggled on or off, with range presets that slide the chart through the history.
struct HistoryChartSection: View {
    let account: AccountUi
    let history: HistoryChartModel
    @Environment(AppModel.self) private var model
    @Environment(\.openingAccount) private var opening
    @State private var domain = Date.now ... Date.now.addingTimeInterval(7 * 86_400)
    /// The preset the chart sits on, or nil once the user drags it away.
    @State private var placedRange: String?
    /// The account whose chart was placed on its first range: later charts keep the user's place.
    @State private var placedAccountId: String?

    var body: some View {
        Group {
            if let chart = history.chart {
                section(chart)
            } else if !history.loaded && hasLongWindow {
                Section {
                    ProgressView()
                        .frame(maxWidth: .infinity, minHeight: 196)
                } header: {
                    Text("Usage history").sectionTitle()
                }
            }
        }
    }

    /// Whether the account has a weekly or monthly limit, so the history is worth waiting for.
    private var hasLongWindow: Bool {
        account.windows.contains { window in
            (window.kind == "weekly" || window.kind == "monthly") && window.resetsAtEpochSeconds != nil
                && !window.isUnlimited && !window.isInformational
        }
    }

    /// The first chart of an account opens on the current period. A newer one keeps the preset the
    /// chart sits on, so a new period moves it along, or the longest one left when that preset went.
    /// A chart the user dragged stays where it is.
    private func placeChart(_ chart: HistoryChartUi) {
        if placedAccountId != account.id {
            placedAccountId = account.id
            place(HistoryRanges.shared.PERIOD, animated: false)
        } else if let placedRange {
            let range = chart.ranges.contains(placedRange) ? placedRange : chart.ranges.last ?? HistoryRanges.shared.PERIOD
            place(range, animated: false)
        }
    }

    private func section(_ chart: HistoryChartUi) -> some View {
        Section {
            VStack(alignment: .leading, spacing: 10) {
                if chart.windows.count > 1 {
                    limitChips(chart)
                }
                if chart.ranges.count > 1 {
                    Picker("Range", selection: rangeBinding) {
                        ForEach(chart.ranges, id: \.self) { range in
                            Text(Self.rangeLabel(range)).tag(Optional(range))
                        }
                    }
                    .pickerStyle(.segmented)
                }
                // Reserve the plot's space now. Laying out its marks can stall the opening zoom.
                Group {
                    if opening {
                        ProgressView().frame(maxWidth: .infinity)
                    } else {
                        HistoryChart(
                            chart: chart,
                            shown: history.shownWindows,
                            lead: history.leadWindow,
                            series: history.series,
                            showsLeft: model.showsLeft,
                            providerId: account.providerId,
                            domain: $domain,
                            onPan: { placedRange = nil }
                        )
                    }
                }
                .frame(height: 196)
                .animation(.smooth(duration: 0.35), value: history.shownIds)

                if let lead = history.leadWindow {
                    ProjectionText(lead: lead, showsLeft: model.showsLeft)
                }
            }
            .onChange(of: chart, initial: true) { _, chart in placeChart(chart) }
        } header: {
            HStack(alignment: .firstTextBaseline) {
                Text("Usage history").sectionTitle()
                Spacer()
                Text("dashed = even pace")
                    .alloFont(.footnote)
                    .textCase(nil)
            }
        }
    }

    private func limitChips(_ chart: HistoryChartUi) -> some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                ForEach(Array(chart.windows.enumerated()), id: \.element.id) { slot, window in
                    LimitChip(
                        label: PaceTexts.chartWindowLabel(window.label, providerId: account.providerId),
                        slot: slot,
                        providerId: account.providerId,
                        isOn: history.shownIds.contains(window.id)
                    ) {
                        withAnimation(.smooth(duration: 0.35)) {
                            let shown = history.shownIds
                            history.toggle(window.id)
                            // The period follows the shortest limit shown, so it moves with them.
                            if history.shownIds != shown, placedRange == HistoryRanges.shared.PERIOD {
                                place(HistoryRanges.shared.PERIOD, animated: false)
                            }
                        }
                    }
                }
            }
        }
        .scrollIndicators(.hidden)
        .scrollClipDisabled()
    }

    /// The preset the chart sits on, or none once the user scrolls away from it.
    private var rangeBinding: Binding<String?> {
        Binding(
            get: { placedRange },
            set: { range in if let range { place(range, animated: true) } }
        )
    }

    private func place(_ range: String, animated: Bool) {
        guard let chart = history.chart else { return }
        let ids = history.shownIds
        let start = Date(epochSeconds: chart.rangeStartEpochSeconds(range: range, shownIds: ids))
        let end = Date(epochSeconds: chart.rangeEndEpochSeconds(range: range, shownIds: ids))
        let move = {
            domain = start ... max(end, start.addingTimeInterval(3600))
            placedRange = range
        }
        if animated {
            withAnimation(.smooth(duration: 0.45), move)
        } else {
            move()
        }
    }

    static func rangeLabel(_ range: String) -> LocalizedStringKey {
        switch range {
        case HistoryRanges.shared.ONE_MONTH: "1M"
        case HistoryRanges.shared.THREE_MONTHS: "3M"
        case HistoryRanges.shared.ONE_YEAR: "1Y"
        default: "Period"
        }
    }
}

/// Where the lead limit is heading. Its own view, so sliding the chart does not redo the sentence.
private struct ProjectionText: View {
    let lead: HistoryWindowUi
    let showsLeft: Bool
    @ScaledMetric(relativeTo: .footnote) private var minHeight = 34.0

    var body: some View {
        // The countdown to the limit moves on between syncs.
        TimelineView(.everyMinute) { context in
            Text(PaceTexts.projection(lead.summary, showsLeft: showsLeft, at: context.date))
        }
            .alloFont(.footnote)
            .foregroundStyle(.secondary)
            .frame(minHeight: minHeight, alignment: .topLeading)
            .contentTransition(.opacity)
            .animation(.easeInOut(duration: 0.2), value: lead.id)
    }
}

/// A limit's toggle: its colour and marker, filled while the limit is on the chart.
private struct LimitChip: View {
    let label: String
    let slot: Int
    let providerId: String
    let isOn: Bool
    let action: () -> Void
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let color = ProviderColors.part(providerId: providerId, slot: slot, colorScheme: colorScheme)
        Button(action: action) {
            HStack(spacing: 6) {
                Image(systemName: isOn ? Self.symbols[slot % Self.symbols.count] : "circle.dashed")
                    .font(.system(size: 9, weight: .bold))
                    .foregroundStyle(isOn ? color : .secondary)
                    .contentTransition(.symbolEffect(.replace))
                Text(label)
                    .alloFont(.subheadline)
                    .foregroundStyle(isOn ? .primary : .secondary)
            }
            .padding(.horizontal, 12)
            .padding(.vertical, 6)
            .background {
                Capsule()
                    .fill(isOn ? color.opacity(colorScheme == .dark ? 0.24 : 0.14) : .clear)
                    .strokeBorder(isOn ? color.opacity(0.5) : Color.secondary.opacity(0.4), lineWidth: 1)
            }
        }
        .buttonStyle(.plain)
        .sensoryFeedback(.selection, trigger: isOn)
        .accessibilityAddTraits(isOn ? .isSelected : [])
        .accessibilityIdentifier("chart-limit-\(label)")
    }

    /// The SF Symbols of the chart's markers, in the same order.
    private static let symbols = ["circle.fill", "square.fill", "diamond.fill", "triangle.fill", "pentagon.fill", "plus"]
}
