import HeadroomKit
import SwiftUI

/// The Stats tab's cards, in the Android order. A card without enough history says what it is
/// waiting for.
struct StatsList: View {
    let stats: StatsUi
    @Environment(\.quotaPalette) private var palette

    var body: some View {
        if #available(iOS 26, *) {
            list.navigationSubtitle(Text(subtitle))
        } else {
            list
        }
    }

    private var list: some View {
        List {
            if #unavailable(iOS 26) {
                Text(subtitle)
                    .alloFont(.footnote)
                    .foregroundStyle(.secondary)
                    .listRowBackground(Color.clear)
            }
            ResetScoreCard(score: stats.resetScore)
            if let usage = stats.resetUsage, !usage.isEmpty {
                ResetUsageCard(periods: usage)
                    .listRowBackground(palette.surface)
            }
            SharesCard(shares: stats.shares)
            HeatmapCard(heatmap: stats.heatmap, coverageDays: stats.coverageDays?.intValue)
            Section {
                HighlightsRow(closestCall: stats.closestCall, allHits: allHits, biggestDay: stats.biggestDay)
            }
            .listRowBackground(palette.hero)
            LeftOverCard(leftOver: stats.leftOver)
            SparklinesCard(sparklines: stats.sparklines)
            Text("Statistics use each account's weekly limit, or its longest limit period if it has no weekly limit.")
                .alloFont(.footnote)
                .foregroundStyle(.secondary)
                .listRowBackground(Color.clear)
        }
        .listSectionSpacing(.compact)
        .scrollContentBackground(.hidden)
        .background(palette.canvas)
    }

    private var subtitle: LocalizedStringKey {
        if stats.isDemo { return "Example stats from demo data" }
        switch stats.coverageDays?.intValue {
        case nil: return "No history yet. It builds up with every sync."
        case 0: return "From today's history"
        case let days?: return "From ^[\(days) day](inflect: true) of history"
        }
    }

    /// Every recorded reset hit the limit, so there is no close call to tell.
    private var allHits: Bool {
        guard let score = stats.resetScore else { return false }
        return score.total > 0 && score.clean == 0
    }
}
