import SwiftUI

/// The provider signs in with an API key the user pastes.
struct ApiKeyStep: View {
    var providerId: String = ""
    let providerName: String
    let showsProviderName: Bool
    let keyRejected: Bool
    var rejection: String? = nil
    var isHub = false
    let onSubmit: (String) -> Void
    @State private var key = ""

    var body: some View {
        Form {
            Section {
                SecureField("API key", text: $key)
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                Button("Save key", action: submit)
                    .disabled(key.isEmpty)
            } header: {
                if showsProviderName { Text(providerName) }
            } footer: {
                if keyRejected {
                    Text(Texts.apiKeyRejection(providerId: providerId, providerName: providerName, rejection: rejection))
                        .alloFont(.footnote)
                        .foregroundStyle(.red)
                } else {
                    Text(isHub
                        ? "Paste your API key. Headroom sends it to your hub, and does not keep it on this device."
                        : "Paste your API key. Headroom keeps it in the Keychain on this device only.")
                        .alloFont(.footnote)
                }
            }
        }
    }

    private func submit() {
        onSubmit(key)
    }
}
