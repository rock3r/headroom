import HeadroomKit
import SwiftUI

/// One account on the overview, as the Android card: the big number, the main bar with its pace
/// tick, any monthly bar beside it, the session bar and the pace chip. Stale numbers are faded; the
/// way out is not.
struct AccountCard: View {
    let account: AccountUi
    let provider: ProviderUi?
    var showsDisclosure = false
    var onSignIn: () -> Void = {}
    @Environment(AppModel.self) private var model
    @Environment(\.dynamicTypeSize) private var typeSize

    var body: some View {
        let header = typeSize.isAccessibilitySize
            ? AnyLayout(VStackLayout(alignment: .leading))
            : AnyLayout(HStackLayout())
        VStack(alignment: .leading, spacing: 10) {
            header {
                AccountHeader(account: account, provider: provider)
                if let primary = account.primary {
                    VStack(alignment: typeSize.isAccessibilitySize ? .leading : .trailing, spacing: 0) {
                        Text("\(Int((model.showsLeft ? primary.leftPercent : primary.usedPercent).rounded()))%")
                            .alloFont(.number, size: 32, relativeTo: .title)
                            .contentTransition(.numericText())
                            .accountSource(.percent)
                        Text(Texts.quotaLabel(primary.kind, left: model.showsLeft))
                            .alloFont(.caption, weight: 600)
                            .foregroundStyle(.secondary)
                            .accountSource(.caption)
                    }
                    .layoutPriority(1)
                    .opacity(account.signInExpired ? 0.55 : 1)
                }
                if showsDisclosure && !typeSize.isAccessibilitySize {
                    Image(systemName: "chevron.forward")
                        .alloFont(.caption2, weight: 700)
                        .foregroundStyle(.tertiary)
                        .accessibilityHidden(true)
                }
            }
            CardMeters(account: account)
                .opacity(account.signInExpired ? 0.55 : 1)
                .saturation(account.signInExpired ? 0.2 : 1)
            if account.signInExpired {
                SignInExpiredRow(
                    dataFrom: account.updatedAtEpochSeconds.map { Date(epochSeconds: $0.int64Value) },
                    providerId: account.providerId,
                    providerName: account.providerName,
                    usesApiKey: account.usesApiKey,
                    authReason: account.authReason,
                    onSignIn: onSignIn
                )
            } else if let error = account.error {
                Text(Texts.syncError(error))
                    .alloFont(.footnote)
                    .foregroundStyle(.red)
            }
        }
        .accessibilityElement(children: .combine)
    }
}
