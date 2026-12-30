import HeadroomKit
import SwiftUI

/// The accounts that were moved to the hub with their spare resets, and one answer for them all.
/// Until then, the hub does not use these resets by itself.
struct HubResetsCheck: View {
    let accounts: [AccountUi]
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            ForEach(Self.ordered(accounts)) { account in
                VStack(alignment: .leading, spacing: 8) {
                    HStack(spacing: 10) {
                        ProviderAvatar(provider: model.provider(id: account.providerId), size: 28)
                        VStack(alignment: .leading) {
                            Text(verbatim: account.title)
                            if account.label != account.title {
                                Text(verbatim: account.label).alloFont(.footnote).foregroundStyle(.secondary)
                            }
                        }
                    }
                    if Self.holdsNone(account) {
                        Text("No spare resets").alloFont(.subheadline).foregroundStyle(.secondary)
                    }
                    ForEach(account.resets?.pools.filter { $0.available > 0 } ?? [], content: ResetPoolRow.init)
                }
                .padding(.vertical, 4)
            }
            Button("The list is right") { model.confirmResets(accounts) }
                .disabled(model.hubLive?.isLive != true)
        } header: {
            Text("Check the spare resets")
        } footer: {
            Text("A device may have used one of these just before you moved its account. If you see one that you used already, wait until it is gone from this list. Until you confirm, the hub uses no reset of these accounts by itself.")
                .alloFont(.footnote)
        }
    }

    /// The accounts with something to check come first.
    static func ordered(_ accounts: [AccountUi]) -> [AccountUi] {
        accounts.filter { !holdsNone($0) } + accounts.filter(holdsNone)
    }

    private static func holdsNone(_ account: AccountUi) -> Bool { account.resets?.holdsNone ?? true }
}
