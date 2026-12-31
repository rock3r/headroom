import HeadroomKit
import SwiftUI

/// The accounts that were moved to the hub with their spare resets, and one answer for them all.
/// Until then, the hub does not use these resets by itself.
struct HubResetsCheck: View {
    let accounts: [AccountUi]
    @Environment(AppModel.self) private var model

    var body: some View {
        let (holding, empty) = Self.split(accounts)
        Section {
            ForEach(holding) { account in
                VStack(alignment: .leading, spacing: 8) {
                    name(account)
                    ForEach(account.resets?.pools.filter { $0.available > 0 } ?? [], content: ResetPoolRow.init)
                }
                .padding(.vertical, 4)
            }
            // There is nothing to check about these, so they are one line until the user opens it.
            if !empty.isEmpty {
                DisclosureGroup {
                    ForEach(empty, content: name)
                } label: {
                    Text("^[\(empty.count) account](inflect: true) without spare resets")
                        .alloFont(.subheadline)
                        .foregroundStyle(.secondary)
                }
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

    private func name(_ account: AccountUi) -> some View {
        HStack(spacing: 10) {
            ProviderAvatar(provider: model.provider(id: account.providerId), size: 28)
            VStack(alignment: .leading) {
                Text(verbatim: account.title)
                if account.label != account.title {
                    Text(verbatim: account.label).alloFont(.footnote).foregroundStyle(.secondary)
                }
            }
        }
    }

    /// The accounts with something to check, and those without.
    static func split(_ accounts: [AccountUi]) -> (holding: [AccountUi], empty: [AccountUi]) {
        (accounts.filter { !holdsNone($0) }, accounts.filter(holdsNone))
    }

    private static func holdsNone(_ account: AccountUi) -> Bool { account.resets?.holdsNone ?? true }
}
