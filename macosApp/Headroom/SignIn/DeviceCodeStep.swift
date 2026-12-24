import HeadroomKit
import SwiftUI

/// The user enters the code at the provider's address, on any device, while the app waits.
struct DeviceCodeStep: View {
    let provider: ProviderUi?
    let step: SignInUiDeviceCode
    @Environment(\.openURL) private var openURL

    var body: some View {
        StepLayout(
            provider: provider, title: "Enter this code",
            detail: "Open the \(step.providerName) page on any device and enter the code."
        ) {
            Text(step.userCode)
                .font(.system(size: 34, weight: .semibold, design: .monospaced))
                .minimumScaleFactor(0.5)
                .lineLimit(1)
                .textSelection(.enabled)
                .padding(.horizontal, 22)
                .padding(.vertical, 12)
                .background(.quaternary.opacity(0.6), in: .rect(cornerRadius: 14, style: .continuous))
                // Letter by letter, as the user has to type it.
                .accessibilityLabel(step.userCode.map(String.init).joined(separator: " "))
            HStack {
                CopyButton(title: "Copy Code", text: step.userCode)
                if let url = URL(string: step.verificationUrl) {
                    Button("Open \(url.host() ?? step.verificationUrl)", systemImage: "safari") { openURL(url) }
                        .keyboardShortcut(.defaultAction)
                }
            }
            WaitingLine(text: "Waiting for you to confirm")
        }
    }
}
