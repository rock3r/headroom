import HeadroomKit
import SwiftUI

/// The provider's page is open in the user's browser. Headroom picks up the result by itself; the
/// user can paste the code the page shows instead.
struct BrowserStep: View {
    let provider: ProviderUi?
    let step: SignInUiBrowser
    let onSubmit: (String) -> Void
    @State private var code = ""
    @State private var showsCode = false
    @FocusState private var codeFocused: Bool
    @Environment(\.openURL) private var openURL
    @Environment(\.calm) private var calm

    var body: some View {
        StepLayout(
            provider: provider, title: "Finish in your browser",
            detail: "Sign in to \(step.providerName) on the page that opened. Headroom picks up the result by itself."
        ) {
            WaitingLine(text: "Waiting for the browser")
            HStack {
                Button("Open the Page Again", systemImage: "safari", action: reopen)
                CopyButton(title: "Copy Link", text: step.authorizationUrl)
            }
            VStack(spacing: 10) {
                if !step.codeRejected {
                    Button("Paste a code instead") {
                        withAnimation(Motion.expand.unless(calm)) { showsCode.toggle() }
                    }
                    .buttonStyle(.link)
                }
                if showsCode || step.codeRejected { codeField }
            }
        }
    }

    private var codeField: some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack {
                TextField("Code from the page", text: $code)
                    .accessibilityLabel("Code from the page")
                    .textFieldStyle(.roundedBorder)
                    .autocorrectionDisabled()
                    .focused($codeFocused)
                    .onAppear { codeFocused = true }
                    .onSubmit(submit)
                Button("Continue", action: submit)
                    .keyboardShortcut(.defaultAction)
                    .disabled(trimmed.isEmpty)
            }
            if step.codeRejected {
                Text("That code did not work. Copy it again from the page.")
                    .font(.callout)
                    .foregroundStyle(.alarmInk)
            }
        }
        .transition(.opacity)
    }

    private var trimmed: String { code.trimmingCharacters(in: .whitespacesAndNewlines) }

    private func submit() {
        guard !trimmed.isEmpty else { return }
        onSubmit(trimmed)
    }

    private func reopen() {
        if let url = URL(string: step.authorizationUrl) { openURL(url) }
    }
}
