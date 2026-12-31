import HeadroomKit
import SwiftUI

/// How a redeem ended, and what the user can do next.
struct RedeemFinished: View {
    let step: RedeemUiFinished
    let account: AccountUi
    let onClose: () -> Void
    let onSignIn: () -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Label(RedeemTexts.outcomeTitle(step.outcome), systemImage: symbol)
                .alloFont(.title2, weight: 700)
            Text(cannotSignIn ? RedeemTexts.zCodeOnHub : RedeemTexts.outcomeBody(step, provider: account.providerName))
            if let retry = step.retryAfterEpochSeconds?.int64Value {
                Text("Try again after \(Formats.long(Date(epochSeconds: retry))).")
                    .foregroundStyle(.secondary)
            }
            if step.outcome == "success" && account.isRefreshing {
                ProgressView("Updating your usage…")
            }
            if step.canUseAnother {
                Button("Use another spare reset", action: model.headroom.resets.redeem.useAnother)
            }
            HStack {
                Spacer()
                Button(step.outcome == "success" ? "Done" : "Close", action: onClose)
                if step.outcome == "signInAgain", !cannotSignIn {
                    Button("Sign in again", action: onSignIn)
                        .buttonStyle(.borderedProminent)
                }
                if step.outcome == "noCredit", account.resets?.canAskForMore == true {
                    Button("Ask for a spare reset", action: ask)
                        .buttonStyle(.borderedProminent)
                }
                if step.canTryAgain {
                    Button(step.outcome == "changed" ? "Look again" : "Try again", action: model.headroom.resets.redeem.tryAgain)
                        .buttonStyle(.borderedProminent)
                }
                if step.canCheckAgain {
                    Button("Check again", action: model.headroom.resets.redeem.checkAgain)
                        .buttonStyle(.borderedProminent)
                }
            }
            .padding(.top, 8)
        }
    }

    private var cannotSignIn: Bool { step.outcome == "signInAgain" && account.signsInToZCodeElsewhere }

    private func ask() {
        model.headroom.resets.redeem.start(accountId: account.id, askForMore: true)
    }

    private var symbol: String {
        switch step.outcome {
        case "success": "checkmark.circle"
        case "nothingToReset", "unconfirmed": "info.circle"
        default: "exclamationmark.triangle"
        }
    }
}
