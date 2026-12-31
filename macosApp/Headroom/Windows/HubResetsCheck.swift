import HeadroomKit
import SwiftUI

/// The accounts that were moved to the hub with their spare resets, and one answer for them all.
/// Until then, the hub does not use these resets by itself.
struct HubResetsCheck: View {
    let accounts: [AccountUi]
    @Environment(AppModel.self) private var model
    @State private var isOpen = false

    var body: some View {
        let (holding, empty) = Self.split(accounts)
        Section {
            ForEach(holding, content: resets)
            // There is nothing to check about these, so they are one line until the user opens it.
            if !empty.isEmpty {
                withoutResets(empty.count)
                if isOpen { ForEach(empty, content: name) }
            }
            HStack {
                Spacer()
                Button("The List Is Right") { model.confirmResets(accounts) }
                    .disabled(model.hubLive?.isLive != true)
            }
        } header: {
            Text("Check the spare resets")
        } footer: {
            Text("If one of these was used already, wait until it is gone from the list. Until you confirm, the hub uses none of them by itself.")
                .font(.callout)
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// The resets stand under the account's name, so its logo shows where each account starts.
    private func resets(_ account: AccountUi) -> some View {
        HStack(alignment: .top, spacing: 10) {
            badge(account)
            VStack(alignment: .leading, spacing: 10) {
                HStack(alignment: .firstTextBaseline) {
                    names(account)
                    Spacer()
                    Text(account.resets.map(HubTexts.spareResets) ?? "").foregroundStyle(.quietInk)
                }
                ForEach(account.resets?.pools.filter { $0.available > 0 } ?? []) { pool in
                    ResetPoolLine(pool: pool, usedBefore: nil)
                }
            }
        }
        .padding(.vertical, 4)
    }

    private func name(_ account: AccountUi) -> some View {
        HStack(spacing: 10) {
            badge(account)
            names(account)
        }
    }

    private func badge(_ account: AccountUi) -> some View {
        ProviderBadge(provider: model.provider(id: account.providerId), size: 28).accessibilityHidden(true)
    }

    private func names(_ account: AccountUi) -> some View {
        VStack(alignment: .leading, spacing: 1) {
            Text(verbatim: account.title)
            if account.label != account.title {
                Text(verbatim: account.label).font(.callout).foregroundStyle(.quietInk)
            }
        }
    }

    /// The whole line opens the list. macOS draws the focus ring of a `DisclosureGroup` in a form next
    /// to its arrow, and not around it.
    private func withoutResets(_ count: Int) -> some View {
        Button { isOpen.toggle() } label: {
            HStack(spacing: 6) {
                Image(systemName: "chevron.right")
                    .font(.system(size: 10, weight: .semibold))
                    .rotationEffect(.degrees(isOpen ? 90 : 0))
                    .accessibilityHidden(true)
                Text("^[\(count) account](inflect: true) without spare resets")
                Spacer()
            }
            .foregroundStyle(.quietInk)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityValue(isOpen ? Text("Open") : Text("Closed"))
    }

    /// The accounts with something to check, and those without.
    static func split(_ accounts: [AccountUi]) -> (holding: [AccountUi], empty: [AccountUi]) {
        (accounts.filter { !holdsNone($0) }, accounts.filter(holdsNone))
    }

    private static func holdsNone(_ account: AccountUi) -> Bool { account.resets?.holdsNone ?? true }
}
