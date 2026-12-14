import HeadroomKit
import SwiftUI

/// "Your accounts", with up to four of their avatars overlapping, as on Android.
struct AccountsRow: View {
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette

    var body: some View {
        HStack(spacing: 12) {
            if accounts.isEmpty {
                Image(systemName: "person.2.fill")
                    .foregroundStyle(palette.contrast)
                    .frame(width: 44, height: 44)
                    .background(palette.accent, in: PolarShape(lobes: 9, depth: 0.06))
                    .accessibilityHidden(true)
            }
            VStack(alignment: .leading, spacing: 2) {
                Text("Your accounts")
                    .alloFont(.headline)
                Text(summary)
                    .alloFont(.footnote)
                    .foregroundStyle(palette.ink)
            }
            Spacer()
            HStack(spacing: -10) {
                ForEach(accounts.prefix(4)) { account in
                    ProviderAvatar(provider: model.provider(id: account.providerId), size: 28)
                        .background(.background, in: .circle)
                }
            }
        }
    }

    private var accounts: [AccountUi] {
        guard let overview = model.overview, !overview.isDemo else { return [] }
        return overview.accounts
    }

    private var summary: String {
        accounts.isEmpty
            ? String(localized: "Add your subscriptions to see your own limits")
            : Formats.inflected("^[\(accounts.count) account](inflect: true)")
    }
}
