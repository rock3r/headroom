import HeadroomKit
import SwiftUI

/// What a reset gives back, before it is used, as the Android confirmation.
struct RedeemConfirm: View {
    let step: RedeemUiConfirm
    let providerName: String
    let onConfirm: () -> Void
    let onBack: () -> Void
    let onClose: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            Text(title)
                .alloFont(.title2, weight: 700)
            Text(RedeemTexts.scope(step.pool))
            Group {
                if let expiry = step.pool.soonestExpiryEpochSeconds?.int64Value {
                    let date = Formats.long(Date(epochSeconds: expiry))
                    Text(step.pool.available > 1
                        ? "Headroom uses the one that expires first, on \(date)."
                        : "It expires on \(date).")
                }
                // Claude's weekly day does not move when a reset is used.
                if step.keepsWeeklyDay {
                    Text("Your weekly limit still resets on its usual day.")
                }
            }
            .foregroundStyle(.secondary)
            // When the resets expire at different times, the list shows which ones are left after.
            if step.pool.expiryLines.count > 1 {
                ExpiryList(lines: step.pool.expiryLines)
            }
            if step.pool.canUseNow {
                Text("You cannot undo this.")
            }
            if step.mayHaveUsedOne {
                RedeemWarning(text: "Your last spare reset was never confirmed, so it may have been used. This could be a second one.")
            }
            if step.pool.isEarly {
                RedeemWarning(text: "You still have usage left. A spare reset does not add to it, so what is left is lost.")
            }
            if step.pool.status == "waitingForLimit" {
                RedeemWarning(text: "You can use this spare reset once you reach a limit. You are not at a limit now.")
            }
            if step.pool.status == "notUsableYet" {
                RedeemWarning(text: "\(providerName) does not let you use this spare reset yet. Try again later.")
            }
            HStack {
                Button(step.canGoBack ? "Back" : "Not now", action: step.canGoBack ? onBack : onClose)
                Spacer()
                Button("Use spare reset", systemImage: "arrow.counterclockwise", action: onConfirm)
                    .buttonStyle(.borderedProminent)
                    .disabled(!step.pool.canUseNow)
            }
            .padding(.top, 8)
        }
    }

    private var title: LocalizedStringKey {
        step.pool.available <= 1 ? "Use this spare reset?" : "Use 1 of your \(step.pool.available) spare resets?"
    }
}
