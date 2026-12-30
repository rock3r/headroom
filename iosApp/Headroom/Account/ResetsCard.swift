import HeadroomKit
import SwiftUI

/// An account's usage-limit resets, as the Android card: how many, what they give back, when they
/// expire, its notes, and the buttons to use one or ask for another. A stale account keeps the card,
/// faded, with no buttons.
struct ResetsCard: View {
    let account: AccountUi
    let resets: AccountResetsUi
    /// False for a demo account, or one whose sign-in expired.
    let canAct: Bool
    /// A hub that nobody can ask may still use these resets.
    var isHeld = false
    let onUse: () -> Void
    let onAsk: () -> Void

    var body: some View {
        Section {
            if isHeld, !resets.holdsNone {
                Text("A hub may still use these resets, so Headroom does not. To change that, open Headroom Hub in Settings.")
                    .alloFont(.footnote)
                    .foregroundStyle(.secondary)
            }
            if let reason = resets.ineligibleReason {
                Text(reason)
                    .foregroundStyle(.secondary)
            } else if resets.requiresSignIn {
                if !account.signInExpired {
                    signInNotice
                }
            } else if resets.holdsNone {
                VStack(alignment: .leading, spacing: 4) {
                    Text("No spare resets available")
                    Text("Spare resets show here when \(account.providerName) gives them out.")
                        .alloFont(.footnote)
                        .foregroundStyle(.secondary)
                }
                if resets.canAskForMore { footer }
            } else {
                if resets.showsSummary {
                    HStack {
                        Text("Available now")
                        Spacer()
                        ResetCount(resets: resets)
                    }
                }
                ForEach(resets.pools) { pool in
                    ResetPoolRow(pool: pool)
                }
                footer
            }
        } header: {
            Label("Spare resets", systemImage: "arrow.counterclockwise")
                .sectionTitle()
        }
        .opacity(account.signInExpired ? 0.55 : 1)
    }

    @ViewBuilder
    private var footer: some View {
        if canAct && resets.canRedeem && resets.hasFooter {
            ForEach(resets.notes, id: \.self) { note in
                Label(note == "queued"
                      ? "Queued spare resets become usable after the ones before them."
                      : "You can use this spare reset once you reach a limit. You are not at a limit now.",
                      systemImage: "info.circle")
                    .alloFont(.footnote)
                    .foregroundStyle(.secondary)
            }
            if resets.pools.contains(where: \.isOffered) {
                Button("Use spare reset", systemImage: "arrow.counterclockwise", action: onUse)
                    .disabled(!resets.pools.contains(where: \.canUseNow))
            }
            if resets.canAskForMore {
                Button("Ask for a spare reset", systemImage: "gift", action: onAsk)
            }
        }
    }

    private var signInNotice: some View {
        let service = RedeemTexts.signInService(account.providerId, providerName: account.providerName)
        return VStack(alignment: .leading, spacing: 6) {
            Text("Want to see your spare resets?")
                .alloFont(.headline)
            Text("\(account.providerName) spare resets need a separate sign-in to \(service).")
                .alloFont(.subheadline)
                .foregroundStyle(.secondary)
            if canAct {
                Button("Sign in to \(service)", action: onUse)
                    .buttonStyle(.borderedProminent)
            }
        }
    }
}
