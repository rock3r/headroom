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
            ForEach(holding, content: resets)
            // There is nothing to check about these, so they are one line until the user opens it.
            if !empty.isEmpty {
                DisclosureGroup {
                    ForEach(empty, content: name)
                } label: {
                    Text("^[\(empty.count) account](inflect: true) without spare resets").foregroundStyle(.quietInk)
                }
            }
            HStack {
                Spacer()
                Button("The List Is Right") { model.confirmResets(accounts) }
                    .disabled(model.hubLive?.isLive != true)
            }
        } header: {
            Text("Check the spare resets")
        } footer: {
            Text("A device may have used one of these just before you moved its account. If you see one that you used already, wait until it is gone from this list. Until you confirm, the hub uses no reset of these accounts by itself.")
                .font(.callout)
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    private func resets(_ account: AccountUi) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            LabeledContent {
                Text(account.resets.map(SpareResetTexts.summary) ?? "")
            } label: {
                Text(verbatim: account.title)
                if account.label != account.title { Text(verbatim: account.label) }
            }
            ForEach(account.resets?.pools.filter { $0.available > 0 } ?? []) { pool in
                ResetPoolLine(pool: pool, usedBefore: nil, showsQueued: true)
            }
        }
    }

    private func name(_ account: AccountUi) -> some View {
        LabeledContent {} label: {
            Text(verbatim: account.title)
            if account.label != account.title { Text(verbatim: account.label) }
        }
    }

    /// The accounts with something to check, and those without.
    static func split(_ accounts: [AccountUi]) -> (holding: [AccountUi], empty: [AccountUi]) {
        (accounts.filter { !holdsNone($0) }, accounts.filter(holdsNone))
    }

    private static func holdsNone(_ account: AccountUi) -> Bool { account.resets?.holdsNone ?? true }
}
