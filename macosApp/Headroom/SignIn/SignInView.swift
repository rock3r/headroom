import HeadroomKit
import SwiftUI

/// Adding an account, or signing one in again. It shows the step HeadroomKit's sign-in is at; the
/// steps are the same as on Android and iOS. Closing the window cancels the sign-in.
struct SignInView: View {
    let mode: SignInMode
    let onClose: () -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(spacing: 0) {
            step
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .id(stepName)
                .transition(.opacity)
            if showsBack {
                Divider()
                HStack {
                    Button("Choose Another Provider", systemImage: "chevron.backward", action: model.headroom.signIn.cancel)
                        .buttonStyle(.borderless)
                    Spacer()
                }
                .padding(14)
            }
        }
        .animation(Motion.swap, value: stepName)
        .frame(width: 480, height: 456)
        .onAppear(perform: startSigningInAgain)
    }

    @ViewBuilder
    private var step: some View {
        switch model.signInStep {
        case let browser as SignInUiBrowser:
            BrowserStep(provider: provider(browser.providerId), step: browser, onSubmit: { api.submitCode(code: $0) })
        case let device as SignInUiDeviceCode:
            DeviceCodeStep(provider: provider(device.providerId), step: device)
        case let apiKey as SignInUiApiKey:
            ApiKeyStep(provider: provider(apiKey.providerId), step: apiKey, onSubmit: { api.submitApiKey(key: $0) })
        case let starting as SignInUiStarting:
            WaitingStep(provider: provider(starting.providerId), title: "Getting the sign-in ready", detail: starting.providerName)
        case let finishing as SignInUiFinishing:
            WaitingStep(provider: provider(finishing.providerId), title: "Finishing sign-in",
                        detail: String(localized: "Getting your \(finishing.providerName) limits…"))
        case let success as SignInUiSuccess:
            SuccessStep(accountLabel: success.accountLabel, onAnother: mode == .add ? api.cancel : nil, onDone: onClose)
        case let failed as SignInUiFailed:
            FailedStep(provider: provider(failed.providerId), error: failed.error, onRetry: api.retry)
        default:
            if mode == .add {
                ProviderPicker(providers: model.providers) { api.start(providerId: $0.id, accountId: nil) }
            } else {
                ProgressView("Getting the sign-in ready")
            }
        }
    }

    /// Changes only when the step does, not when a step only gets a new error.
    private var stepName: String {
        String(describing: type(of: model.signInStep))
    }

    private var showsBack: Bool {
        guard mode == .add else { return false }
        return switch model.signInStep {
        case is SignInUiBrowser, is SignInUiDeviceCode, is SignInUiApiKey, is SignInUiFailed: true
        default: false
        }
    }

    private var api: HeadroomSignIn { model.headroom.signIn }

    private func provider(_ id: String) -> ProviderUi? { model.provider(id: id) }

    private func startSigningInAgain() {
        if case let .again(accountId, providerId, _) = mode {
            api.start(providerId: providerId, accountId: accountId)
        }
    }
}
