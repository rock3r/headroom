import HeadroomKit
import SwiftUI

/// An account's spare resets in its open row: how many there are, what they give back, when they
/// expire, and the button to use one. Using one happens right here, step by step.
struct ResetsSection: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model
    @Environment(\.calm) private var calm

    var body: some View {
        if let resets = account.resets {
            VStack(alignment: .leading, spacing: 8) {
                header(resets)
                // The old step goes at once, and only the new words fade in, so no two texts are ever
                // over each other.
                Group {
                    if isInFlow {
                        ResetFlowView(account: account)
                    } else {
                        ResetsSummary(account: account, resets: resets)
                    }
                }
                .transition(.identity)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .animation(Motion.expand.unless(calm), value: stage)
        }
    }

    private var isInFlow: Bool { model.resetAccountId == account.id }

    /// Changes with every step, so that the card grows and shrinks with each one.
    private var stage: String {
        guard isInFlow else { return "summary" }
        return "\(type(of: model.redeemStep)) \(type(of: model.zCodeStep)) \(model.resetFlow.isRenewingZCode)"
    }

    private func header(_ resets: AccountResetsUi) -> some View {
        HStack(alignment: .firstTextBaseline) {
            Label("Spare resets", systemImage: "arrow.counterclockwise")
                .font(.system(size: 11, weight: .semibold))
                .foregroundStyle(.quietInk)
                .accessibilityAddTraits(.isHeader)
            Spacer()
            // One kind says its own number below.
            if resets.showsSummary, resets.pools.count > 1, !isInFlow {
                Text(resets.queued > 0 ? "\(resets.availableNow) available (+\(resets.queued))" : "\(resets.availableNow) available")
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                    .help(countDescription(resets))
                    .accessibilityLabel(countDescription(resets))
            }
        }
    }

    private func countDescription(_ resets: AccountResetsUi) -> String {
        let now = String(localized: "\(Words.spareResets(resets.availableNow)) available now")
        guard resets.queued > 0 else { return now }
        let queued = resets.queued == 1
            ? String(localized: "1 more is queued: it should unlock after these are used.")
            : String(localized: "\(resets.queued) more are queued: they should unlock after these are used.")
        return "\(now). \(queued)"
    }
}

/// What the user can do about an account's spare resets.
enum ResetButton { case use, ask, signIn }

extension AppModel {
    /// None for the sample accounts, for an account whose sign-in expired, and while a reset is at work.
    func resetButtons(_ account: AccountUi) -> [ResetButton] {
        guard let resets = account.resets, !isDemo, !account.signInExpired, !isResetBusy, resets.ineligibleReason == nil else { return [] }
        if resets.requiresSignIn { return [.signIn] }
        guard resets.canRedeem, resets.hasFooter, automaticResetAccountId != account.id, !isSettling(account) else { return [] }
        let canUse = resets.pools.contains { $0.isOffered && $0.canUseNow }
        return (canUse ? [.use] : []) + (resets.canAskForMore ? [.ask] : [])
    }
}

/// The spare resets at rest.
private struct ResetsSummary: View {
    let account: AccountUi
    let resets: AccountResetsUi
    @Environment(AppModel.self) private var model
    @AppStorage(ResetHabits.useBeforeKey) private var useBefore = 0

    var body: some View {
        let buttons = model.resetButtons(account)
        VStack(alignment: .leading, spacing: 8) {
            if let reason = resets.ineligibleReason {
                ResetDetail(Text(reason))
            } else if resets.requiresSignIn {
                ResetDetail(account.signInExpired
                    ? Text("Sign in again to see your spare resets.")
                    : Text("\(account.providerName) spare resets need a separate sign-in to \(service)."))
            } else if resets.holdsNone {
                VStack(alignment: .leading, spacing: 2) {
                    Text("None available").font(.system(size: 12))
                    ResetDetail(Text("Spare resets show here when \(account.providerName) gives them out."))
                }
            } else {
                ForEach(resets.pools) { ResetPoolLine(pool: $0, isExperimental: account.providerId == "claude" && resets.canRedeem) }
                // The reset that was just used is still in the list.
                if model.automaticResetAccountId == account.id {
                    ResetDetail(Text("Using the spare reset that is about to expire…"))
                } else if model.isSettling(account) {
                    ResetDetail(Text("Updating your usage…"))
                } else {
                    if isUsedBeforeExpiry { ResetDetail(Text("Headroom uses it \(useBefore) minutes before it expires, if that gives you something back.")) }
                    if !buttons.isEmpty { notes }
                }
            }
            if let failure = model.automaticFailures[account.id] { ResetDetail(Text(failure)) }
            if let used = model.automaticResets[account.id], used.timeIntervalSinceNow > -7 * 86_400 {
                ResetDetail(Text("Headroom used a spare reset for you on \(Formats.long(used))."))
            }
            if !buttons.isEmpty { actions(buttons) }
        }
        .opacity(account.signInExpired ? 0.7 : 1)
    }

    private var service: String { RedeemTexts.signInService(account.providerId, providerName: account.providerName) }

    private var isUsedBeforeExpiry: Bool {
        !model.isDemo && !account.signInExpired && resets.canRedeem && ResetHabits.choices.contains(useBefore)
            && resets.pools.contains { $0.canUseNow && $0.soonestExpiryEpochSeconds != nil }
    }

    private var notes: some View {
        ForEach(resets.notes, id: \.self) { note in
            ResetDetail(Text(note == "queued"
                    ? "Queued spare resets become usable after the ones before them."
                    : "You can use this spare reset once you reach a limit. You are not at a limit now."))
        }
    }

    /// The buttons, and the account's bell at the end of their line.
    private func actions(_ buttons: [ResetButton]) -> some View {
        ViewThatFits(in: .horizontal) {
            HStack(spacing: 8) {
                ForEach(buttons, id: \.self, content: button)
                Spacer(minLength: 8)
                AccountBell(account: account)
            }
            VStack(alignment: .leading, spacing: 8) {
                ForEach(buttons.dropLast(), id: \.self, content: button)
                HStack(spacing: 8) {
                    buttons.last.map(button)
                    Spacer(minLength: 8)
                    AccountBell(account: account)
                }
            }
        }
        .buttonStyle(CardButtonStyle())
        .padding(.top, 2)
    }

    @ViewBuilder
    private func button(_ button: ResetButton) -> some View {
        switch button {
        case .use:
            Button("Use Spare Reset…") { model.startReset(accountId: account.id, askForMore: false) }
                .accessibilityLabel("Use a spare reset for \(account.title)")
        case .ask:
            Button("Ask for a Spare Reset") { model.startReset(accountId: account.id, askForMore: true) }
                .accessibilityLabel("Ask \(account.providerName) for a spare reset")
        case .signIn:
            Button("Sign In to \(service)…") { model.signInForResets(accountId: account.id) }
        }
    }
}

/// One pool of spare resets: its name and count, what one gives back, and when each one expires.
private struct ResetPoolLine: View {
    let pool: ResetPoolUi
    let isExperimental: Bool

    var body: some View {
        VStack(alignment: .leading, spacing: 2) {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Text(pool.label)
                    .font(.system(size: 12, weight: .medium))
                if isExperimental { ExperimentalTag() }
                Spacer(minLength: 8)
                if let status = RedeemTexts.status(pool.status) {
                    Text(status)
                        .font(.system(size: 11, weight: .medium))
                        .foregroundStyle(.quietInk)
                }
                Text(pool.available > 0 ? "\(pool.available) available" : "None available")
                    .font(.system(size: 12, weight: .medium).monospacedDigit())
                    .fixedSize()
            }
            .frame(minHeight: StepTitle.height)
            ResetDetail(Text(RedeemTexts.scope(pool)))
            ResetExpiries(lines: pool.expiryLines)
        }
        .accessibilityElement(children: .combine)
    }
}

/// Headroom found out by itself how this works, and it can stop working.
struct ExperimentalTag: View {
    var body: some View {
        Text("Experimental")
            .font(.system(size: 10, weight: .semibold))
            .padding(.horizontal, 6)
            .padding(.vertical, 1)
            .background(.primary.opacity(0.1), in: .capsule)
            .fixedSize()
    }
}

/// Fades in where it is, once it is there.
struct FadesIn: ViewModifier {
    @State private var isIn = false
    @Environment(\.isRendering) private var isRendering

    func body(content: Content) -> some View {
        content
            .opacity(isIn || isRendering ? 1 : 0)
            .onAppear { withAnimation(Motion.swap) { isIn = true } }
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
            .foregroundStyle(.quietInk)
            .fixedSize(horizontal: false, vertical: true)
    }
}
