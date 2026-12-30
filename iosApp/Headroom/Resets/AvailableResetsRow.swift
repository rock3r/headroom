import HeadroomKit
import SwiftUI

/// An account with resets to use: how many, what they give back, when the first expires, and the
/// button to use one. A tap on the row opens the account.
struct AvailableResetsRow: View {
    let account: AccountUi
    let canUse: Bool
    let transitions: Namespace.ID
    let onUse: () -> Void
    let onAsk: () -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        if let resets = account.resets {
            let link = AccountLink(accountId: account.id, showsResets: true)
            HStack(spacing: 12) {
                AccountNavigationLink(link: link, namespace: transitions) {
                    HStack(spacing: 12) {
                        ProviderAvatar(provider: model.provider(id: account.providerId), size: 32)
                            .accountSource(.badge)
                        VStack(alignment: .leading, spacing: 3) {
                            HStack(spacing: 4) {
                                Text("\(account.title) ·")
                                ResetCount(resets: resets)
                                    .alloFont(.body)
                            }
                            Text(scope(resets))
                                .alloFont(.footnote)
                                .foregroundStyle(.secondary)
                            if let expiry = Self.soonestExpiry(in: resets.pools) {
                                Text("The first one expires \(Formats.long(Date(epochSeconds: expiry)))")
                                    .alloFont(.footnote)
                                    .foregroundStyle(.secondary)
                            }
                        }
                    }
                }
                .accessibilityHint("Open details")
                Spacer()
                let actions = ResetRowActions.make(
                    canAct: canUse && !account.signInExpired && !model.isHeld(account),
                    requiresSignIn: resets.requiresSignIn, canRedeem: resets.canRedeem,
                    canAsk: resets.canAskForMore, hasResets: resets.pools.contains { $0.available > 0 }
                )
                if actions.contains(.signIn) {
                    Button("Sign in to ZCode", action: onUse)
                        .buttonStyle(.bordered)
                }
                if actions.contains(.use) {
                    Button("Use", action: onUse)
                        .buttonStyle(.bordered)
                        .disabled(!resets.pools.contains(where: \.canUseNow))
                        .accessibilityLabel("Use a spare reset on \(account.title)")
                }
                if actions.contains(.ask) {
                    Button("Ask for a spare reset", action: onAsk)
                        .buttonStyle(.bordered)
                }
            }
        }
    }

    static func soonestExpiry(in pools: [ResetPoolUi]) -> Int64? {
        pools.filter(\.isOffered).compactMap { $0.soonestExpiryEpochSeconds?.int64Value }.min()
    }

    /// The single pool's scope, or the neutral line for several.
    private func scope(_ resets: AccountResetsUi) -> LocalizedStringKey {
        let offered = resets.pools.filter(\.isOffered)
        if offered.count == 1, let pool = offered.first { return RedeemTexts.scope(pool) }
        return "Resets your current usage limits."
    }
}
