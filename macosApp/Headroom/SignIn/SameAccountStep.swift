import HeadroomKit
import SwiftUI

/// The provider does not say which account this is, and one subscription must not be on the hub
/// twice. No answer stands out, because a wrong one can cost the user a reset.
struct SameAccountStep: View {
    let provider: ProviderUi?
    let step: SignInUiSameAccount
    /// The account that it is, or nil for another one, and whether the user is sure.
    let onAnswer: (String?, Bool) -> Void

    var body: some View {
        StepLayout(
            provider: provider, title: "Is this another account?",
            detail: provider?.signIn == "apiKey"
                ? "Two \(step.providerName) keys can belong to one subscription. Your hub must not have it twice."
                : "\(step.providerName) does not say which account this is. Your hub must not have it twice."
        ) {
            VStack(spacing: 8) {
                // Only the accounts scroll, so the other two answers are always in view.
                ViewThatFits(in: .vertical) {
                    accounts
                    ScrollView { accounts }
                }
                HStack(spacing: 8) {
                    answer("Another account") { onAnswer(nil, true) }
                    answer("Not sure") { onAnswer(nil, false) }
                }
            }
            .controlSize(.large)
            Text("If you are not sure, your hub shows the account, but uses no spare resets for it.")
                .font(.callout)
                .foregroundStyle(.quietInk)
                .multilineTextAlignment(.center)
                .fixedSize(horizontal: false, vertical: true)
        }
    }

    private var accounts: some View {
        VStack(spacing: 8) {
            ForEach(step.accounts, id: \.id) { account in
                answer("Same as \(account.name)") { onAnswer(account.id, true) }
            }
        }
    }

    private func answer(_ title: LocalizedStringKey, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .lineLimit(1)
                .truncationMode(.middle)
                .frame(maxWidth: .infinity)
        }
    }
}
