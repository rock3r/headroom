import HeadroomKit
import SwiftUI

/// The user enters the code at the provider's address, on any device, while the app waits.
struct DeviceCodeStep: View {
    let provider: ProviderUi?
    let step: SignInUiDeviceCode
    @Environment(\.openURL) private var openURL
    @Environment(\.pasteboard) private var pasteboard
    @FocusState private var isOnMainButton: Bool

    var body: some View {
        StepLayout(
            provider: provider, title: "Enter this code",
            detail: "Paste it on the \(step.providerName) page, or enter it there on another device."
        ) {
            HStack(spacing: 12) {
                Text(step.userCode)
                    .font(.system(size: 34, weight: .semibold, design: .monospaced))
                    .minimumScaleFactor(0.5)
                    .lineLimit(1)
                    .textSelection(.enabled)
                    // Letter by letter, as the user has to type it.
                    .accessibilityLabel(step.userCode.map(String.init).joined(separator: " "))
                CopyButton(title: "Copy Code", text: step.userCode)
                    .labelStyle(.iconOnly)
                    .buttonStyle(IconButtonStyle(size: 28))
                    .help("Copy Code")
            }
            .padding(.leading, 22)
            .padding(.trailing, 12)
            .padding(.vertical, 12)
            .background(.quaternary.opacity(0.6), in: .rect(cornerRadius: 14, style: .continuous))
            if let url = URL(string: step.verificationUrl) {
                Button("Copy Code and Open \(url.host() ?? step.verificationUrl)") {
                    pasteboard.copy(step.userCode)
                    openURL(url)
                }
                .keyboardShortcut(.defaultAction)
                .controlSize(.large)
                .focused($isOnMainButton)
            }
            WaitingLine(text: "Waiting for you to confirm")
        }
        // Not the small copy button, which comes first.
        .defaultFocus($isOnMainButton, true)
    }
}
