import HeadroomKit
import SwiftUI

/// An account's usage-limit resets in its open row: how many there are, what they give back, when
/// they expire, and the button to use one. Using one happens right here, step by step.
struct ResetsSection: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model
    @Environment(\.calm) private var calm

    var body: some View {
        if let resets = account.resets {
            VStack(alignment: .leading, spacing: 8) {
                header(resets)
                Group {
                    if isInFlow {
                        ResetFlowView(account: account)
                    } else {
                        ResetsSummary(account: account, resets: resets, canAct: canAct)
                    }
                }
                .transition(.opacity)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .animation(calm ? Motion.swap : Motion.expand, value: stage)
        }
    }

    private var isInFlow: Bool { model.resetAccountId == account.id }

    /// Not for the sample accounts, nor for one whose sign-in expired.
    private var canAct: Bool { !model.isDemo && !account.signInExpired && !model.isResetBusy }

    /// Changes with every step, so that each one moves in.
    private var stage: String {
        guard isInFlow else { return "summary" }
        return "\(type(of: model.redeemStep)) \(type(of: model.zCodeStep)) \(model.resetFlow.isRenewingZCode)"
    }

    private func header(_ resets: AccountResetsUi) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Label("Resets", systemImage: "arrow.counterclockwise")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.secondary)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            // One kind says its own number below.
            if resets.showsSummary, resets.pools.count > 1, !isInFlow {
                Text(resets.queued > 0 ? "\(resets.availableNow) (+\(resets.queued))" : "\(resets.availableNow)")
                    .font(.system(size: 13, weight: .semibold, design: .rounded).monospacedDigit())
                    .help(countDescription(resets))
                    .accessibilityLabel(countDescription(resets))
            }
        }
    }

    private func countDescription(_ resets: AccountResetsUi) -> String {
        let now = Formats.inflected("^[\(resets.availableNow) reset](inflect: true) available now")
        guard resets.queued > 0 else { return now }
        let queued = resets.queued == 1
            ? String(localized: "1 more is queued: it should unlock after these are used.")
            : String(localized: "\(resets.queued) more are queued: they should unlock after these are used.")
        return "\(now). \(queued)"
    }
}

/// The resets at rest.
private struct ResetsSummary: View {
    let account: AccountUi
    let resets: AccountResetsUi
    let canAct: Bool
    @Environment(AppModel.self) private var model
    @AppStorage(ResetHabits.useBeforeKey) private var useBefore = 0

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            if let reason = resets.ineligibleReason {
                ResetDetail(Text(reason))
            } else if resets.requiresSignIn {
                if account.signInExpired {
                    ResetDetail(Text("Sign in again to see your resets."))
                } else {
                    signInNotice
                }
            } else if resets.holdsNone {
                VStack(alignment: .leading, spacing: 2) {
                    Text("No resets available").font(.system(size: 12))
                    ResetDetail(Text("New resets show here when \(account.providerName) gives them out."))
                }
                if resets.canAskForMore { actions }
            } else {
                ForEach(resets.pools) { ResetPoolLine(pool: $0) }
                // The reset that was just used is still in the list.
                if model.automaticResetAccountId == account.id {
                    ResetDetail(Text("Using the reset that is about to expire…"))
                } else if model.isSettling(account) {
                    ResetDetail(Text("Updating your usage…"))
                } else {
                    if isUsedBeforeExpiry { ResetDetail(Text("Headroom uses it \(useBefore) minutes before it expires, if that gives you something back.")) }
                    actions
                }
            }
            if let failure = model.automaticFailures[account.id] { ResetDetail(Text(failure)) }
            if let used = model.automaticResets[account.id], used.timeIntervalSinceNow > -7 * 86_400 {
                ResetDetail(Text("Headroom used a reset for you on \(Formats.long(used))."))
            }
        }
        .opacity(account.signInExpired ? 0.55 : 1)
    }

    private var isUsedBeforeExpiry: Bool {
        canAct && resets.canRedeem && ResetHabits.choices.contains(useBefore)
            && resets.pools.contains { $0.canUseNow && $0.soonestExpiryEpochSeconds != nil }
    }

    @ViewBuilder
    private var actions: some View {
        if canAct && resets.canRedeem && resets.hasFooter {
            ForEach(resets.notes, id: \.self) { note in
                ResetDetail(Text(note == "queued"
                        ? "Queued resets become usable after the ones before them."
                        : "You can use this reset once you reach a limit. You are not at a limit now."))
            }
            let usable = resets.pools.contains { $0.isOffered && $0.canUseNow }
            if usable || resets.canAskForMore {
                HStack(spacing: 8) {
                    if usable {
                        Button("Use a Reset…", action: use)
                            .accessibilityLabel("Use a reset for \(account.title)")
                    }
                    if resets.canAskForMore {
                        Button("Ask for a Reset Card", systemImage: "gift", action: ask)
                            .accessibilityLabel("Ask \(account.providerName) for a reset card")
                    }
                }
                .buttonStyle(ChipButtonStyle())
            }
        }
    }

    private var signInNotice: some View {
        let service = RedeemTexts.signInService(account.providerId, providerName: account.providerName)
        return VStack(alignment: .leading, spacing: 6) {
            ResetDetail(Text("\(account.providerName) resets need a separate sign-in to \(service)."))
            if canAct {
                Button("Sign In to \(service)…") { model.signInForResets(accountId: account.id) }
                    .buttonStyle(ChipButtonStyle())
            }
        }
    }

    private func use() { model.startReset(accountId: account.id, askForMore: false) }

    private func ask() { model.startReset(accountId: account.id, askForMore: true) }
}

/// One pool of resets: its name and count, what a reset gives back, and when each one expires.
private struct ResetPoolLine: View {
    let pool: ResetPoolUi

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(pool.label)
                    .font(.system(size: 12))
                Spacer(minLength: 8)
                if let status = RedeemTexts.status(pool.status) {
                    Text(status)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(.secondary)
                }
                Text(count)
                    .font(.system(size: 12, weight: .medium, design: .rounded).monospacedDigit())
                    .fixedSize()
                    .accessibilityLabel(countDescription)
            }
            ResetDetail(Text(RedeemTexts.scope(pool)))
            ResetExpiries(lines: pool.expiryLines)
        }
        .accessibilityElement(children: .combine)
    }

    private var count: String {
        if let total = pool.total?.intValue { return String(localized: "\(pool.available) of \(total)") }
        if pool.available > 0 { return String(localized: "\(pool.available) available") }
        return String(localized: "None right now")
    }

    private var countDescription: String {
        guard let total = pool.total?.intValue else { return count }
        return total == 1
            ? String(localized: "\(pool.available) of 1 reset left")
            : String(localized: "\(pool.available) of \(total) resets left")
    }
}

/// When each reset of a pool expires, one short line each, as HeadroomKit lists them.
struct ResetExpiries: View {
    let lines: [ExpiryLineUi]

    var body: some View {
        if !lines.isEmpty {
            VStack(alignment: .leading, spacing: 1) {
                ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                    ResetDetail(Text(text(line)).monospacedDigit())
                }
            }
        }
    }

    private func text(_ line: ExpiryLineUi) -> String {
        let count = Int(line.count)
        switch line.kind {
        case "at":
            let when = line.atEpochSeconds.map { Formats.long(Date(epochSeconds: $0.int64Value)) } ?? ""
            return count == 1 ? String(localized: "Expires \(when)") : String(localized: "\(count) expire \(when)")
        case "noExpiry":
            return count == 1 ? String(localized: "No expiry") : String(localized: "\(count) with no expiry")
        default:
            return String(localized: "and \(count) more")
        }
    }
}

/// The small quiet text under a line.
struct ResetDetail: View {
    let text: Text

    init(_ text: Text) { self.text = text }

    var body: some View {
        text
            .font(.system(size: 11))
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }
}
