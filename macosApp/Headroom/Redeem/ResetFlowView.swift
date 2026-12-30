import HeadroomKit
import SwiftUI

/// The step the reset is at. The steps are HeadroomKit's, the same as on iOS and Android.
struct ResetFlowView: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model
    @Environment(PanelState.self) private var panel

    var body: some View {
        if model.resetFlow.isRenewingZCode {
            ZCodeStep(account: account)
        } else if model.resetFlow.isCheckingOffer {
            BusyStep(text: "Checking your limits…")
        } else {
            switch model.redeemStep {
            case let step as RedeemUiChoosePool:
                ChoosePoolStep(pools: step.pools)
            case let step as RedeemUiConfirm:
                ConfirmStep(step: step, account: account)
            case is RedeemUiResetting:
                BusyStep(text: "Resetting your usage…")
            case is RedeemUiChecking:
                BusyStep(text: "Checking again…")
            case let step as RedeemUiFinished:
                FinishedStep(step: step, account: account, onSignIn: { signIn(after: step.outcome) })
            case is RedeemUiAsking:
                BusyStep(text: "Asking \(account.providerName) for a spare reset…")
            case let step as RedeemUiAnswered:
                AnsweredStep(step: step, account: account, onSignIn: { signIn(after: step.answer) })
            case is RedeemUiSignInRequired:
                ZCodeStep(account: account)
            default:
                EmptyView()
            }
        }
    }

    /// Z.AI's resets use ZCode's sign-in, which is separate from the account's. For the others it
    /// is the account that has to sign in again.
    private func signIn(after result: String) {
        guard result == "signInAgain" else { return }
        if account.providerId == "zai" {
            model.renewZCodeSignIn(askForMore: model.resetFlow.askForMore || model.redeemStep is RedeemUiAnswered)
        } else {
            model.closeReset()
            panel.actions.signIn(account)
        }
    }
}

/// An account with resets for different limits: which one to use.
private struct ChoosePoolStep: View {
    let pools: [ResetPoolUi]
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            StepTitle(Text("Which limit do you want to reset?"))
            ForEach(pools) { pool in
                Button {
                    model.headroom.resets.redeem.choosePool(poolId: pool.id)
                } label: {
                    PoolChoice(pool: pool)
                }
                .buttonStyle(PressableStyle())
            }
            HStack {
                Spacer()
                Button("Not Now", action: model.closeReset)
                    .buttonStyle(CardButtonStyle())
            }
        }
    }
}

private struct PoolChoice: View {
    let pool: ResetPoolUi
    @State private var hovered = false

    var body: some View {
        HStack(spacing: 8) {
            VStack(alignment: .leading, spacing: 2) {
                Text("\(pool.label) · \(pool.available) available")
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                ResetDetail(Text(RedeemTexts.scope(pool)))
            }
            Spacer(minLength: 0)
            Image(systemName: "chevron.right")
                .font(.system(size: 10, weight: .semibold))
                .foregroundStyle(.quietInk)
                .accessibilityHidden(true)
        }
        .padding(.horizontal, 10)
        .padding(.vertical, 8)
        .background(.primary.opacity(hovered ? 0.09 : 0.05), in: .rect(cornerRadius: 10))
        .overlay { FocusRing(shape: .rect(cornerRadius: 10), outset: 0) }
        .contentShape(.rect(cornerRadius: 10))
        .onHover { hovered = $0 }
        .animation(Motion.press, value: hovered)
        .accessibilityElement(children: .combine)
    }
}

/// What a reset gives back, before it is used.
private struct ConfirmStep: View {
    let step: RedeemUiConfirm
    let account: AccountUi
    @Environment(AppModel.self) private var model
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            StepTitle(title).modifier(FadesIn())
            // As in the summary, where this step came from, and in the same place.
            ResetDetail(Text(RedeemTexts.scope(step.pool)))
            VStack(alignment: .leading, spacing: 4) {
                if step.pool.available > 1, let expiry = step.pool.soonestExpiryEpochSeconds?.int64Value {
                    ResetDetail(Text("This uses the one that expires first, on \(Formats.long(Date(epochSeconds: expiry)))."))
                }
                // Claude's weekly day does not move when a reset is used.
                if step.keepsWeeklyDay {
                    ResetDetail(Text("Your weekly limit still resets on its usual day."))
                }
                Text("This can't be undone.").font(.system(size: 11, weight: .semibold))
            }
            .modifier(FadesIn())
            if let warning {
                Label { Text(warning) } icon: { Image(systemName: "exclamationmark.circle") }
                    .font(.system(size: 11))
                    .fixedSize(horizontal: false, vertical: true)
            }
            HStack(spacing: 8) {
                Button(step.canGoBack ? "Back" : "Not Now", action: { model.stepBackInReset() })
                    .buttonStyle(CardButtonStyle())
                HoldToConfirmButton(
                    title: "Hold to use spare reset",
                    armedTitle: "Press again to use it",
                    tint: ProviderColors(providerId: account.providerId, colorScheme: colorScheme).accent,
                    action: model.headroom.resets.redeem.confirm
                )
                .disabled(!step.pool.canUseNow)
            }
            .padding(.top, 4)
            .modifier(FadesIn())
        }
    }

    private var title: Text {
        step.pool.available <= 1 ? Text("Use this spare reset?") : Text("Use 1 of your \(step.pool.available) spare resets?")
    }

    private var warning: LocalizedStringKey? {
        if step.mayHaveUsedOne, step.pool.canUseNow {
            return "Your last spare reset was never confirmed, so it may have been used. This could be a second one."
        }
        if let used = step.usedAtEpochSeconds?.int64Value, step.pool.canUseNow {
            return "A spare reset was used on \(Formats.long(Date(epochSeconds: used))), and \(account.providerName) may still count it. This could be a second one."
        }
        return switch step.pool.status {
        case "waitingForLimit": "You can use this spare reset once you reach a limit. You are not at a limit now."
        case "notUsableYet": "\(account.providerName) does not let you use this spare reset yet. Try again later."
        default: step.pool.isEarly ? "You still have usage left. A spare reset does not add to it, so what is left is lost." : nil
        }
    }
}

/// The provider is working. There is nothing to press, and nothing to close.
private struct BusyStep: View {
    let text: LocalizedStringKey

    var body: some View {
        HStack(spacing: 8) {
            ProgressView().controlSize(.small)
            Text(text).font(.system(size: 12))
        }
        .frame(maxWidth: .infinity, minHeight: 30, alignment: .leading)
        .accessibilityElement(children: .combine)
    }
}

/// How it ended, and what the user can do next. It stays until the user moves on.
private struct FinishedStep: View {
    let step: RedeemUiFinished
    let account: AccountUi
    let onSignIn: () -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            StepTitle(Text(SpareResetTexts.outcomeTitle(step.outcome)), symbol: symbol, isWarning: isWarning, takesFocus: true)
            if !succeeded || step.resetsLeft != nil {
                ResetDetail(Text(cannotSignIn ? SpareResetTexts.zCodeOnHub : SpareResetTexts.outcomeBody(step, provider: account.providerName)))
            }
            if let retry = step.retryAfterEpochSeconds?.int64Value {
                ResetDetail(Text("Try again after \(Formats.long(Date(epochSeconds: retry)))."))
            }
            if succeeded, account.isRefreshing || model.isSettling(account) {
                ResetDetail(Text("Updating your usage…"))
            }
            HStack(spacing: 8) {
                Spacer()
                Button(succeeded ? "Done" : "Close", action: model.closeReset)
                if step.outcome == "signInAgain", !cannotSignIn {
                    Button("Sign In Again…", action: onSignIn)
                }
                if step.outcome == "noCredit", account.resets?.canAskForMore == true {
                    Button("Ask for a Spare Reset") { model.startReset(accountId: account.id, askForMore: true) }
                }
                if step.canUseAnother {
                    Button("Use Another…", action: model.headroom.resets.redeem.useAnother)
                }
                if step.canTryAgain {
                    Button(step.outcome == "changed" ? "Look Again…" : "Try Again", action: model.headroom.resets.redeem.tryAgain)
                }
                if step.canCheckAgain {
                    Button("Check Again", action: model.headroom.resets.redeem.checkAgain)
                }
            }
            .buttonStyle(CardButtonStyle())
        }
    }

    private var succeeded: Bool { step.outcome == "success" }

    private var cannotSignIn: Bool { step.outcome == "signInAgain" && account.signsInToZCodeElsewhere }

    private var isWarning: Bool { !["success", "nothingToReset"].contains(step.outcome) }

    private var symbol: String {
        if succeeded { return "checkmark.circle.fill" }
        return isWarning ? "exclamationmark.triangle" : "info.circle"
    }
}

/// What the provider said when asked for another reset.
private struct AnsweredStep: View {
    let step: RedeemUiAnswered
    let account: AccountUi
    let onSignIn: () -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            StepTitle(Text(RedeemTexts.answerTitle(step.answer)), symbol: granted ? "gift" : "info.circle", takesFocus: true)
            ResetDetail(Text(cannotSignIn ? SpareResetTexts.zCodeOnHub : RedeemTexts.answerBody(step.answer, provider: account.providerName)))
            if let retry = step.retryAfterEpochSeconds?.int64Value {
                ResetDetail(Text("Ask again after \(Date(epochSeconds: retry), format: .dateTime.weekday().hour().minute())."))
            }
            HStack(spacing: 8) {
                Spacer()
                Button(granted ? "Later" : "Close", action: model.closeReset)
                if step.answer == "signInAgain", !cannotSignIn {
                    Button("Sign In Again…", action: onSignIn)
                }
                if granted {
                    Button("Use It Now…", action: model.headroom.resets.redeem.useNow)
                }
            }
            .buttonStyle(CardButtonStyle())
        }
    }

    private var granted: Bool { step.answer == "granted" }

    private var cannotSignIn: Bool { step.answer == "signInAgain" && account.signsInToZCodeElsewhere }
}

private extension AccountUi {
    /// The account is on a hub that does not let this Mac renew its sign-in to ZCode.
    var signsInToZCodeElsewhere: Bool { providerId == "zai" && resets?.canSignIn == false }
}

/// Z.AI's resets need a sign-in to ZCode, separate from the API key the account uses. Its page opens
/// in the browser, and the reset goes on after it.
private struct ZCodeStep: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model

    var body: some View {
        switch model.zCodeStep {
        case is ServiceSignInUiStarting:
            BusyStep(text: "Getting the sign-in ready…")
        case is ServiceSignInUiReading, is ServiceSignInUiDone:
            BusyStep(text: "Signed in. Getting your spare resets…")
        case is ServiceSignInUiWaiting:
            step(
                text: Text("Sign in to ZCode in your browser. Headroom carries on when you are done."),
                button: "Open the Page Again"
            )
        case let failed as ServiceSignInUiFailed:
            step(
                text: Text(HubTexts.signInError(failed.error) ?? RedeemTexts.zCodeError(
                    failed.error, otherAccount: failed.otherAccount, expectedAccount: failed.expectedAccount
                )),
                button: "Try Again", isWarning: true
            )
        default:
            step(
                text: Text("\(account.providerName) spare resets need a separate sign-in to ZCode. Your API key cannot see or use them."),
                button: "Sign In to ZCode…"
            )
        }
    }

    private func step(text: Text, button: LocalizedStringKey, isWarning: Bool = false) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            StepTitle(Text("Sign in to ZCode"), symbol: isWarning ? "exclamationmark.triangle" : nil, isWarning: isWarning)
            ResetDetail(text)
            HStack(spacing: 8) {
                Spacer()
                Button("Cancel", action: model.closeReset)
                Button(button, action: model.startZCodeSignIn)
            }
            .buttonStyle(CardButtonStyle())
        }
    }
}

/// A step's title. The result of a step takes VoiceOver's focus, so it is read out by itself.
struct StepTitle: View {
    let title: Text
    var symbol: String?
    var isWarning = false
    var takesFocus = false
    @AccessibilityFocusState private var isFocused: Bool
    static let height = 18.0

    init(_ title: Text, symbol: String? = nil, isWarning: Bool = false, takesFocus: Bool = false) {
        self.title = title
        self.symbol = symbol
        self.isWarning = isWarning
        self.takesFocus = takesFocus
    }

    var body: some View {
        HStack(spacing: 6) {
            if let symbol {
                Image(systemName: symbol)
                    .foregroundStyle(isWarning ? AnyShapeStyle(.primary) : AnyShapeStyle(.quietInk))
                    .accessibilityHidden(true)
            }
            title.fixedSize(horizontal: false, vertical: true)
        }
        .font(.system(size: 13, weight: .semibold))
        .frame(minHeight: Self.height)
        .accessibilityElement(children: .combine)
        .accessibilityAddTraits(.isHeader)
        .accessibilityFocused($isFocused)
        .onAppear { if takesFocus { isFocused = true } }
        // One result can follow another, as after "Check Again".
        .onChange(of: title) { if takesFocus { isFocused = true } }
    }
}
