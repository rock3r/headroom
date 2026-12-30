import HeadroomKit
import SwiftUI

/// The screen for the step the sign-in is at.
struct SignInStepView: View {
    let mode: SignInView.Mode
    let onReopen: () -> Void
    let onDone: () -> Void
    @Environment(AppModel.self) private var model
    @Environment(\.quotaPalette) private var palette
    @Environment(\.headroomReduceMotion) private var reduced
    @Environment(\.verticalSizeClass) private var height
    @Namespace private var badges
    @Namespace private var names
    @State private var selection: ProviderUi?

    private var headerProvider: ProviderUi? { height == .compact ? nil : selection }

    var body: some View {
        let picking = model.signInStep is SignInUiIdle
        VStack(spacing: 0) {
            if picking, case .add = mode {
                ProviderPicker(providers: model.providers, badges: badges, names: names, onPick: pick)
                    .transition(.opacity.animation(reduced ? nil : .easeOut(duration: 0.12)))
            } else {
                if let provider = headerProvider {
                    VStack(spacing: 8) {
                        ProviderAvatar(provider: provider, size: 72)
                            .matchedGeometryEffect(id: provider.id, in: badges)
                        Text(provider.name)
                            .alloFont(.title2, weight: 700)
                            .multilineTextAlignment(.center)
                            .matchedGeometryEffect(id: provider.id, in: names, properties: .position, anchor: .top)
                            .accessibilityAddTraits(.isHeader)
                    }
                    .padding(.top, 16)
                    .transition(.identity)
                    .zIndex(1)
                }
                step
                    .scrollContentBackground(.hidden)
            }
        }
        .frame(maxWidth: .infinity, maxHeight: .infinity)
        .background(palette.canvas)
        .animation(reduced ? nil : .spring(duration: 0.5, bounce: 0.34), value: picking)
    }

    @ViewBuilder private var step: some View {
        switch model.signInStep {
        case let browser as SignInUiBrowser:
            BrowserStep(codeRejected: browser.codeRejected, onReopen: onReopen, onSubmit: { model.headroom.signIn.submitCode(code: $0) })
        case let device as SignInUiDeviceCode:
            DeviceCodeStep(userCode: device.userCode, verificationUrl: device.verificationUrl)
        case let apiKey as SignInUiApiKey:
            ApiKeyStep(
                providerId: apiKey.providerId,
                providerName: apiKey.providerName,
                showsProviderName: headerProvider == nil,
                keyRejected: apiKey.keyRejected,
                rejection: apiKey.rejection,
                isHub: model.isHub,
                onSubmit: { model.headroom.signIn.submitApiKey(key: $0) }
            )
        case let starting as SignInUiStarting:
            WaitingStep(title: "Getting the sign-in ready", detail: headerProvider == nil ? Text(starting.providerName) : nil)
        case let finishing as SignInUiFinishing:
            WaitingStep(title: "Finishing sign-in", detail: model.isHub
                ? Text("Signed in. Your hub is getting the new limits.")
                : Text("Getting your \(finishing.providerName) limits…"))
        case let same as SignInUiSameAccount:
            SameAccountStep(step: same, usesApiKey: model.provider(id: same.providerId)?.signIn == "apiKey") {
                model.headroom.signIn.answerSameAccount(accountId: $0, isSure: $1)
            }
        case let success as SignInUiSuccess:
            SuccessStep(accountLabel: success.accountLabel, onDone: onDone)
        case let failed as SignInUiFailed:
            FailedStep(error: failed.error, onRetry: model.headroom.signIn.retry)
        default:
            ProgressView()
        }
    }

    private func pick(_ provider: ProviderUi) {
        selection = provider
        model.headroom.signIn.start(providerId: provider.id, accountId: nil)
    }
}
