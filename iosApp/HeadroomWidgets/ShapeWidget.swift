import SwiftUI
import WidgetKit

/// A shape that gets busier as a limit fills up, with the number inside.
struct ShapeWidget: Widget {
    var body: some WidgetConfiguration {
        AppIntentConfiguration(kind: "dev.sebastiano.headroom.shape", intent: AccountsConfiguration.self,
                               provider: SnapshotProvider()) { entry in
            ShapeView(snapshot: entry.snapshot)
                .containerBackground(.fill.tertiary, for: .widget)
        }
        .configurationDisplayName("Shape")
        .description("A shape that gets busier as a limit fills up, with the number inside.")
        .supportedFamilies([.systemSmall, .systemMedium])
    }
}

struct ShapeView: View {
    let snapshot: WidgetSnapshot
    @Environment(\.widgetFamily) private var family

    var body: some View {
        let accounts = Array(snapshot.accounts.prefix(family == .systemMedium ? 4 : 1))
        if snapshot.isDemo || accounts.isEmpty {
            WidgetEmpty(snapshot: snapshot)
        } else if accounts.count == 1, let account = accounts.first {
            cell(account, big: true)
                .widgetURL(WidgetTexts.link(account))
        } else {
            HStack(spacing: 10) {
                ForEach(accounts) { account in
                    Link(destination: WidgetTexts.link(account)) {
                        cell(account, big: false)
                    }
                }
            }
        }
    }

    private func cell(_ account: WidgetSnapshot.Account, big: Bool) -> some View {
        VStack(spacing: 4) {
            UsageShapeView(account: account, snapshot: snapshot, big: big)
            Text(account.name)
                .alloFont(.caption2)
                .lineLimit(1)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(WidgetTexts.gauge(account, left: snapshot.showsLeft))
    }
}

/// The shape for one account: calm while there is room, a flower from 70% used, a clover from 85%.
struct UsageShapeView: View {
    let account: WidgetSnapshot.Account
    let snapshot: WidgetSnapshot
    let big: Bool
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let colors = ProviderColors(providerId: account.providerId, colorScheme: colorScheme)
        PolarShape.forPercent(account.usedPercent)
            .fill(account.needsAttention && !account.signInExpired ? Color.red.opacity(0.85) : colors.accent)
            .aspectRatio(1, contentMode: .fit)
            .overlay {
                if let used = account.currentUsedPercent {
                    Text(WidgetTexts.percent(snapshot.shown(used)))
                        .alloFont(big ? .title : .headline, weight: 700)
                        .foregroundStyle(.white)
                        .minimumScaleFactor(0.5)
                }
            }
            .opacity(account.signInExpired ? 0.5 : 1)
            .overlay(alignment: .topTrailing) { WidgetBadge(account: account) }
    }
}
