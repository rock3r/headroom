import HeadroomKit
import SwiftUI

/// Adding an account, or signing one in again. It shows the step HeadroomKit's sign-in is at; the
/// steps are the same as on Android and iOS. Closing the window cancels the sign-in.
struct SignInView: View {
    let mode: SignInMode
    /// As tall as the providers need, for every step.
    var height = 456.0
    let onClose: () -> Void
    @Environment(AppModel.self) private var model
    /// Cursor goes with one of several Grok accounts, and the user is choosing which.
    @State private var isChoosingGrok = false

    var body: some View {
        VStack(spacing: 0) {
            step
                .frame(maxWidth: .infinity, maxHeight: .infinity)
                .id(stepName)
                .transition(.opacity)
            if showsBack {
                Divider()
                HStack {
                    Button(action: chooseAnother) {
                        Label("Choose Another Provider", systemImage: "chevron.backward")
                            .padding(.horizontal, 4)
                            .frame(minHeight: 20)
                    }
                    Spacer()
                }
                .padding(14)
            }
        }
        .animation(Motion.swap, value: stepName)
        .frame(width: ProviderPicker.width, height: height)
        .onAppear(perform: startSigningInAgain)
    }

    @ViewBuilder
    private var step: some View {
        if isConnectingCursor {
            CursorStep(accounts: model.accountsWithoutCursor, onDone: onClose)
        } else {
            signInStep
        }
    }

    @ViewBuilder
    private var signInStep: some View {
        switch model.signInStep {
        case let browser as SignInUiBrowser:
            BrowserStep(provider: provider(browser.providerId), step: browser, onSubmit: { api.submitCode(code: $0) })
        case let device as SignInUiDeviceCode:
            DeviceCodeStep(provider: provider(device.providerId), step: device)
        case let apiKey as SignInUiApiKey:
            ApiKeyStep(provider: provider(apiKey.providerId), step: apiKey, isHub: model.isHub, onSubmit: { api.submitApiKey(key: $0) })
        case let same as SignInUiSameAccount:
            SameAccountStep(provider: provider(same.providerId), step: same, onAnswer: { api.answerSameAccount(accountId: $0, isSure: $1) })
        case let starting as SignInUiStarting:
            WaitingStep(provider: provider(starting.providerId), title: "Getting the sign-in ready", detail: starting.providerName)
        case let finishing as SignInUiFinishing:
            WaitingStep(provider: provider(finishing.providerId), title: "Finishing sign-in",
                        detail: String(localized: "Getting your \(finishing.providerName) limits…"))
        case let success as SignInUiSuccess:
            SuccessStep(detail: "Signed in as \(success.accountLabel). Your limits are in the menu bar.", onAnother: mode == .add ? api.cancel : nil, onDone: onClose)
        case let failed as SignInUiFailed:
            FailedStep(provider: provider(failed.providerId), reason: Texts.signInError(failed.error), onRetry: api.retry)
        default:
            if mode == .add {
                ProviderPicker(providers: model.providers, cursor: model.cursorOffer, isHub: model.isHub, onPick: pick)
            } else {
                ProgressView("Getting the sign-in ready")
            }
        }
    }

    /// Changes only when the step does, not when a step only gets a new error.
    private var stepName: String {
        isConnectingCursor
            ? "cursor \(model.cursorAccountId == nil) \(type(of: model.cursorStep))"
            : String(describing: type(of: model.signInStep))
    }

    private var isConnectingCursor: Bool { mode == .add && (isChoosingGrok || model.cursorAccountId != nil) }

    private func pick(_ provider: ProviderUi) {
        guard provider.id == ProviderUi.cursorId else {
            api.start(providerId: provider.id, accountId: nil)
            return
        }
        let accounts = model.accountsWithoutCursor
        if accounts.count == 1 { model.connectCursor(accountId: accounts[0].id) } else { isChoosingGrok = true }
    }

    private func chooseAnother() {
        isChoosingGrok = false
        model.cancelCursor()
        api.cancel()
    }

    private var showsBack: Bool {
        guard mode == .add else { return false }
        if isConnectingCursor { return !(model.cursorStep is ServiceSignInUiDone) }
        return switch model.signInStep {
        case is SignInUiBrowser, is SignInUiDeviceCode, is SignInUiApiKey, is SignInUiSameAccount, is SignInUiFailed: true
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
