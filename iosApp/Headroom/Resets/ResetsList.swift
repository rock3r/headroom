import HeadroomKit
import SwiftUI

/// The Resets tab's sections, as the Android Resets screen.
struct ResetsList: View {
    let tab: ResetsTabUi
    let onUse: (AccountUi) -> Void
    let onAsk: (AccountUi) -> Void
    @Namespace private var transitions
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette

    var body: some View {
        if #available(iOS 26, *) {
            list.navigationSubtitle(alertSummary)
        } else {
            list
        }
    }

    private var alertSummary: Text {
        Text(tab.alertWindows == 1
             ? "Alerts are on for \(tab.alertsOn) of 1 window"
             : "Alerts are on for \(tab.alertsOn) of \(tab.alertWindows) windows")
    }

    private var list: some View {
        List {
            if #unavailable(iOS 26) {
                alertSummary
                    .alloFont(.footnote)
                    .foregroundStyle(.secondary)
                    .listRowBackground(Color.clear)
            }
            if !tab.withResets.isEmpty {
                Section {
                    ForEach(tab.withResets) { account in
                        AvailableResetsRow(account: account, canUse: !tab.isDemo, transitions: transitions,
                            onUse: { onUse(account) }, onAsk: { onAsk(account) })
                    }
                } header: {
                    Text("Available resets").sectionTitle()
                }
                .listRowBackground(palette.hero)
            }
            if tab.upcoming.isEmpty {
                Text("No weekly or monthly limits to show yet.")
                    .listRowBackground(Color.clear)
            } else {
                Section {
                    ForEach(tab.upcoming) { reset in
                        UpcomingResetRow(reset: reset, canToggle: !tab.isDemo, transitions: transitions)
                    }
                } header: {
                    Text("Upcoming").sectionTitle()
                }
                .listRowBackground(palette.surface)
            }
            if !tab.history.isEmpty {
                Section {
                    ForEach(tab.history) { history in
                        ResetHistoryRow(history: history, showsLeft: model.showsLeft)
                    }
                } header: {
                    Text(model.showsLeft ? "Left when each window reset" : "Used when each window reset")
                        .sectionTitle()
                } footer: {
                    ResetHistoryLegend(showsLeft: model.showsLeft)
                }
                .listRowBackground(palette.surface)
            }
        }
        .listSectionSpacing(.compact)
        .scrollContentBackground(.hidden)
        .background(palette.canvas)
        .navigationDestination(for: AccountLink.self) { link in
            AccountDetailView(accountId: link.accountId, showsResets: link.showsResets)
                .modifier(AccountZoom(link: link, namespace: transitions))
        }
    }
}
