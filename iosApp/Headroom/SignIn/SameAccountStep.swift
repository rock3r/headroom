import HeadroomKit
import SwiftUI

/// The provider does not say which account this is, and one subscription must not be on the hub
/// twice. No answer stands out, because a wrong one can cost the user a reset.
struct SameAccountStep: View {
    let step: SignInUiSameAccount
    let usesApiKey: Bool
    /// The account that it is, or nil for another one, and whether the user is sure.
    let onAnswer: (String?, Bool) -> Void

    var body: some View {
        Form {
            Section {
                HubStepTitle(
                    title: "Is this another account?",
                    detail: usesApiKey
                        ? "Two \(step.providerName) keys can belong to one subscription. Your hub must not have it twice."
                        : "\(step.providerName) does not say which account this is. Your hub must not have it twice."
                )
                ForEach(step.accounts, id: \.id) { account in
                    Button("Same as \(account.name)") { onAnswer(account.id, true) }
                }
                Button("Another account") { onAnswer(nil, true) }
                Button("Not sure") { onAnswer(nil, false) }
            } footer: {
                Text("If you are not sure, your hub shows the account, but uses no spare resets for it.")
                    .alloFont(.footnote)
            }
        }
    }
}
