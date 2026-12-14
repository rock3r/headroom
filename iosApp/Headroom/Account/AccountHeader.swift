import HeadroomKit
import SwiftUI

/// The account's avatar, name and plan, as at the top of an Android account card.
struct AccountHeader: View {
    let account: AccountUi
    let provider: ProviderUi?

    var body: some View {
        HStack(spacing: 10) {
            ProviderAvatar(provider: provider, size: 44)
                .accountSource(.badge)
            VStack(alignment: .leading, spacing: 2) {
                Text(account.title)
                    .alloFont(.heading, size: 18, relativeTo: .headline)
                    .lineLimit(2)
                // The plan only adds something when it is not the account's name.
                if let plan = account.plan, plan != account.title {
                    Text(plan)
                        .alloFont(.footnote, weight: 500)
                        .foregroundStyle(.secondary)
                        .lineLimit(2)
                }
            }
            Spacer(minLength: 0)
            if account.isRefreshing {
                ProgressView().controlSize(.small).accessibilityLabel("Updating")
            }
        }
    }
}
