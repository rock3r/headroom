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
            VStack(alignment: .leading, spacing: 10) {
                Hairline().padding(.vertical, 2)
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
                .font(.system(size: 12, weight: .semibold))
                .accessibilityAddTraits(.isHeader)
            Spacer()
            if resets.showsSummary, !resets.holdsNone, !isInFlow {
                Text(resets.queued > 0 ? "\(resets.availableNow) ready, \(resets.queued) queued" : "\(resets.availableNow) ready")
                    .font(.system(size: 11).monospacedDigit())
                    .foregroundStyle(.quietInk)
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
enum ResetButton { case use, check, ask, signIn }

extension AppModel {
    /// None for the sample accounts, for an account whose sign-in expired, and while a reset is at work.
    func resetButtons(_ account: AccountUi) -> [ResetButton] {
        guard let resets = account.resets, !isDemo, !account.signInExpired, !isResetBusy, resets.ineligibleReason == nil else { return [] }
        if resets.requiresSignIn { return [.signIn] }
        guard resets.canRedeem, automaticResetAccountId != account.id, !isSettling(account) else { return [] }
        // It comes before another reset, and the last one may be gone from the list.
        if resets.hasUnclearAttempt { return [.check] + (resets.canAskForMore && !isHeld(account) ? [.ask] : []) }
        guard resets.hasFooter else { return [] }
        if isHeld(account) { return [] }
        let canUse = resets.pools.contains { $0.isOffered && $0.canUseNow }
        return (canUse ? [.use] : []) + (resets.canAskForMore ? [.ask] : [])
    }
}

/// The spare resets at rest.
private struct ResetsSummary: View {
    let account: AccountUi
    let resets: AccountResetsUi
    @Environment(AppModel.self) private var model
    @AppStorage(ResetHabits.useBeforeKey) private var useBeforeHere = 0

    /// A hub uses the resets of its accounts itself.
    private var useBefore: Int { model.hubLive.map { Int($0.useResetsMinutes) } ?? useBeforeHere }

    var body: some View {
        let buttons = model.resetButtons(account)
        VStack(alignment: .leading, spacing: 12) {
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
                VStack(alignment: .leading, spacing: 16) {
                    ForEach(resets.pools.filter { !$0.isQueued }) { pool in
                        ResetPoolLine(pool: pool, usedBefore: isUsedBeforeExpiry(pool) ? useBefore : nil)
                    }
                }
                // The reset that was just used is still in the list.
                if model.automaticResetAccountId == account.id {
                    ResetDetail(Text("Using the spare reset that is about to expire…"))
                } else if model.isSettling(account) {
                    ResetDetail(Text("Updating your usage…"))
                } else if !buttons.isEmpty {
                    notes
                }
            }
            if showsPools {
                if model.isHeld(account) {
                    ResetDetail(Text("A hub may still use these resets, so Headroom does not. To change that, open Hub in Settings."))
                }
                if model.isUnchecked(account) { UncheckedResets(account: account) }
            }
            if let failure = model.automaticFailures[account.id] { ResetDetail(Text(failure)) }
            if let used = model.automaticResets[account.id], used.timeIntervalSinceNow > -7 * 86_400 {
                ResetDetail(Text("Headroom used a spare reset for you on \(Formats.long(used))."))
            }
            if buttons.contains(.check) { ResetDetail(Text("The last reset is not confirmed yet.")) }
            if !buttons.isEmpty { actions(buttons) }
            // After the button, which uses one of those above.
            if showsPools { QueuedResets(pools: resets.pools.filter(\.isQueued)) }
        }
        .opacity(account.signInExpired ? 0.7 : 1)
    }

    private var service: String { RedeemTexts.signInService(account.providerId, providerName: account.providerName) }

    private func isUsedBeforeExpiry(_ pool: ResetPoolUi) -> Bool {
        !model.isDemo && !account.signInExpired && resets.canRedeem && ResetHabits.choices.contains(useBefore)
            && model.automaticResetAccountId != account.id && !model.isSettling(account)
            && !model.isHeld(account) && !model.isUnchecked(account)
            && pool.canUseNow && pool.soonestExpiryEpochSeconds != nil
    }

    private var showsPools: Bool { resets.ineligibleReason == nil && !resets.requiresSignIn && !resets.holdsNone }

    /// The heading of the queued ones already says why they wait.
    private var notes: some View {
        ForEach(resets.notes.filter { $0 != "queued" }, id: \.self) { _ in
            ResetDetail(Text("You can use this spare reset once you reach a limit. You are not at a limit now."))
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
        case .check:
            Button("Check the Last Reset…") { model.startReset(accountId: account.id, askForMore: false) }
                .accessibilityLabel("Check the last spare reset for \(account.title)")
        case .ask:
            Button("Ask for a Spare Reset") { model.startReset(accountId: account.id, askForMore: true) }
                .accessibilityLabel("Ask \(account.providerName) for a spare reset")
        case .signIn:
            Button("Sign In to \(service)…") { model.signInForResets(accountId: account.id) }
        }
    }
}

/// This account came from a device, which may have used a reset that the hub does not know.
private struct UncheckedResets: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ResetDetail(Text("Your hub does not use these resets by itself yet, because another device may have used one of them. Is this list right?"))
            Button("The List Is Right") { model.headroom.hub.confirmResets(accountId: account.id) }
                .buttonStyle(CardButtonStyle())
                .accessibilityLabel("The list of spare resets for \(account.title) is right")
        }
    }
}

private extension ResetPoolUi {
    var isQueued: Bool { status == "queued" }
}

/// The spare resets that wait for others, quieter than those the user can use now.
private struct QueuedResets: View {
    let pools: [ResetPoolUi]

    var body: some View {
        if !pools.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text("Queued until the ones before are used")
                    .font(.system(size: 11))
                    .foregroundStyle(.quietInk)
                    .accessibilityAddTraits(.isHeader)
                ForEach(pools) { pool in
                    Hairline()
                    ResetPoolLine(pool: pool, usedBefore: nil)
                }
            }
            .padding(.top, 4)
        }
    }
}

/// A line between things of one kind. The system's own takes its colour from the text around it, and
/// gets too dark there.
private struct Hairline: View {
    var body: some View {
        Rectangle().fill(.primary.opacity(0.12)).frame(height: 1).accessibilityHidden(true)
    }
}

/// One pool of spare resets. What it refills is on the left and when it expires on the right, so both
/// can be read down the list. The provider's own name for it, which can be long, is below.
private struct ResetPoolLine: View {
    let pool: ResetPoolUi
    /// How many minutes before it expires Headroom uses the first one, if it does.
    let usedBefore: Int?

    var body: some View {
        let title = SpareResetTexts.title(pool)
        VStack(alignment: .leading, spacing: 3) {
            HStack(alignment: .firstTextBaseline, spacing: 12) {
                Text(title ?? pool.label)
                    .font(.system(size: 12, weight: .medium))
                    .fixedSize(horizontal: false, vertical: true)
                Spacer(minLength: 0)
                VStack(alignment: .trailing, spacing: 1) {
                    if let status { ResetDetail(Text(status)) }
                    ResetExpiries(lines: pool.expiryLines)
                }
                .fixedSize()
            }
            if title != nil { ResetDetail(Text(pool.label)) }
            if let usedBefore {
                ResetDetail(Text("Headroom uses it \(usedBefore) min before it expires, if it helps."))
                    .help("Headroom leaves it alone when it would give you nothing back.")
            }
        }
        .accessibilityElement(children: .combine)
    }

    /// Why it cannot be used now. The queued ones have a heading for that.
    private var status: LocalizedStringKey? {
        if !pool.isQueued, let status = RedeemTexts.status(pool.status) { return status }
        return pool.available == 0 ? "None available" : nil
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
            VStack(alignment: .trailing, spacing: 1) {
                ForEach(Array(lines.enumerated()), id: \.offset) { _, line in
                    ResetDetail(Text(text(line, when: { Words.moment($0) })).monospacedDigit())
                        .help(text(line, when: Formats.long))
                        .accessibilityLabel(text(line, when: Formats.long))
                }
            }
        }
    }

    private func text(_ line: ExpiryLineUi, when: (Date) -> String) -> String {
        let count = Int(line.count)
        switch line.kind {
        case "at":
            let when = line.atEpochSeconds.map { when(Date(epochSeconds: $0.int64Value)) } ?? ""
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
