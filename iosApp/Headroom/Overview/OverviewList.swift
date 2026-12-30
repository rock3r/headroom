import HeadroomKit
import SwiftUI

/// The overview's sections: the demo notice, the next reset, and the accounts.
struct OverviewList: View {
    let overview: OverviewUi
    /// The account open beside the list on a wide screen.
    var selected: String?
    /// Opens an account beside the list, on a wide screen; nil pushes it instead.
    var onOpen: ((AccountLink) -> Void)?
    let transitions: Namespace.ID
    let onAdd: (OverviewView.Sheet) -> Void
    let onOpenHub: () -> Void
    let onSignIn: (AccountUi) -> Void
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette
    @Environment(\.headroomReduceMotion) private var reduced

    var body: some View {
        if #available(iOS 26, *) {
            list.navigationSubtitle(subtitle)
        } else {
            list
        }
    }

    private var list: some View {
        ScrollView {
            LazyVStack(spacing: 10) {
                if #unavailable(iOS 26) {
                    Text(subtitle)
                        .alloFont(.footnote)
                        .foregroundStyle(.secondary)
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
                HubBanners(onOpenHub: onOpenHub)
                if overview.isDemo {
                    DemoBanner { onAdd(.banner) }
                        .matchedTransitionSource(id: OverviewView.Sheet.banner, in: transitions) {
                            $0.clipShape(.rect(cornerRadius: 20))
                        }
                }
                if let next = overview.nextReset {
                    NextResetCard(next: next, canToggleAlert: !overview.isDemo)
                        .delightAnchor(DelightAnchors.nextReset)
                }
                if overview.accounts.isEmpty, model.hubLive?.hasState == false {
                    ContentUnavailableView {
                        Label("Waiting for your hub", systemImage: "server.rack")
                    } description: {
                        Text("Headroom shows your accounts when your hub answers.")
                    }
                } else if overview.accounts.isEmpty {
                    ContentUnavailableView {
                        Label("No accounts yet", systemImage: "person.crop.circle.badge.plus")
                    } description: {
                        Text("Add one to see how much you have left.")
                    } actions: {
                        Button("Add account") { onAdd(.empty) }
                            .buttonStyle(.borderedProminent)
                            .matchedTransitionSource(id: OverviewView.Sheet.empty, in: transitions)
                    }
                } else {
                    Text("This week")
                        .sectionTitle()
                        .frame(maxWidth: .infinity, alignment: .leading)
                        .padding(.top, 10)
                        .accessibilityAddTraits(.isHeader)
                    ForEach(overview.accounts) { account in
                        if let onOpen {
                            Button {
                                onOpen(AccountLink(accountId: account.id))
                            } label: {
                                card(account)
                            }
                            .buttonStyle(.plain)
                        } else {
                            AccountNavigationLink(link: AccountLink(accountId: account.id),
                                                  namespace: transitions, cornerRadius: 26) {
                                card(account, showsDisclosure: true)
                            }
                            .buttonStyle(.plain)
                        }
                    }
                }
            }
            .padding(.horizontal, 16)
            .padding(.bottom, 16)
        }
        .background(palette.canvas)
        .animation(reduced ? nil : .snappy, value: overview.accounts.map(\.id))
    }

    private func card(_ account: AccountUi, showsDisclosure: Bool = false) -> some View {
        AccountCard(account: account, provider: model.provider(id: account.providerId),
                    showsDisclosure: showsDisclosure) {
            onSignIn(account)
        }
        .padding(16)
        .background(selected == account.id ? palette.hero : palette.surface, in: .rect(cornerRadius: 26))
        .contentShape(.rect(cornerRadius: 26))
        .delightAnchor(account.id)
    }

    /// "3 accounts · synced 5 min ago".
    private var subtitle: String {
        let count = Formats.inflected("^[\(overview.accounts.count) account](inflect: true)")
        let synced = overview.accounts.compactMap { $0.updatedAtEpochSeconds?.int64Value }.max()
            .map { Date(epochSeconds: $0) }
        return "\(count) · \(Formats.synced(synced))"
    }
}
