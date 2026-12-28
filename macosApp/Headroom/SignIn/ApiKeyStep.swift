import HeadroomKit
import SwiftUI

/// The provider signs in with an API key the user pastes.
struct ApiKeyStep: View {
    let provider: ProviderUi?
    let step: SignInUiApiKey
    let isHub: Bool
    let onSubmit: (String) -> Void
    @State private var key = ""
    @FocusState private var isFocused: Bool

    var body: some View {
        StepLayout(
            provider: provider, title: "Paste your API key",
            detail: "Create one in \(Texts.apiKeyConsoleName(providerId: step.providerId, providerName: step.providerName))."
        ) {
            VStack(alignment: .leading, spacing: 8) {
                HStack {
                    SecureField("API key", text: $key)
                        .accessibilityLabel("API key")
                        .textFieldStyle(.roundedBorder)
                        .focused($isFocused)
                        .onSubmit(submit)
                    Button("Save Key", action: submit)
                        .keyboardShortcut(.defaultAction)
                        .disabled(trimmed.isEmpty)
                }
                if step.keyRejected {
                    Text(Texts.apiKeyRejection(providerId: step.providerId, providerName: step.providerName, rejection: step.rejection))
                        .foregroundStyle(.alarmInk)
                } else {
                    Text(isHub
                        ? "Your hub tests the key and keeps it encrypted. This Mac does not keep it."
                        : "Headroom keeps it in the Keychain on this Mac only.")
                        .foregroundStyle(.quietInk)
                }
            }
            .font(.callout)
        }
        .onAppear { isFocused = true }
    }

    private var trimmed: String { key.trimmingCharacters(in: .whitespacesAndNewlines) }

    private func submit() {
        guard !trimmed.isEmpty else { return }
        onSubmit(trimmed)
    }
}
