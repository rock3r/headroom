import HeadroomKit
import SwiftUI

extension HubMoveUi {
    /// The app has asked, or is about to ask, the hub to take the accounts over.
    var isUnderway: Bool { step == .sending || step == .asking }

    /// Which of the waiting accounts leave this Mac without going to the hub.
    static func left(_ accounts: [WaitingAccountUi], moving: Set<String>) -> [String] {
        accounts.filter { !moving.contains($0.id) }.map(\.name)
    }
}

/// Everything that a move has to say, above the page of the hub.
struct HubMoveStatus: View {
    let move: HubMoveUi
    @Environment(AppModel.self) private var model
    @State private var asksToGiveUp = false
    @State private var asksIfOff = false

    var body: some View {
        progress
            .confirmationDialog("Stop waiting for the hub?", isPresented: $asksToGiveUp) {
                Button("Remove From This Mac", role: .destructive, action: moves.giveUp)
                Button("Keep Waiting", role: .cancel) {}
            } message: {
                Text("Your hub may have the accounts already, so Headroom cannot use them here any more. It removes them from this Mac, and you must sign in to them again.")
            }
        if move.step == .none, !move.moved.isEmpty, move.moved != model.seenMove {
            HubMoveResult(accounts: move.moved) { model.seenMove = move.moved }
        }
        if !move.lostProviders.isEmpty {
            HubCard(trouble: .lost(move.lostProviders), address: nil) { _ in asksIfOff = true }
                .confirmationDialog("Is the hub off for good?", isPresented: $asksIfOff) {
                    Button("It Is Off for Good", role: .destructive, action: moves.confirmHubIsOff)
                    Button("Cancel", role: .cancel) {}
                } message: {
                    Text("If that hub runs again with your accounts, it and this Mac can both use a spare reset, and you lose one.")
                }
        }
    }

    @ViewBuilder
    private var progress: some View {
        if let trouble = HubTrouble.move(move) {
            HubCard(trouble: trouble, address: nil) { action in
                if action == .giveUp { asksToGiveUp = true } else { moves.tryAgain() }
            }
        } else if move.isUnderway {
            HubStep(
                title: "Moving your accounts to the hub",
                detail: "Headroom does not refresh them in the meantime. If you quit Headroom now, it continues or cancels the move when you open it again."
            ) {
                WaitingLine(text: move.step == .sending ? "Sending the accounts" : "Waiting for the hub to take them over")
            } buttons: {
                Button("Cancel", role: .cancel, action: moves.cancel)
                    .keyboardShortcut(.cancelAction)
                    .disabled(!move.canCancel)
            }
        } else if move.step == .removing {
            Section { WaitingLine(text: "Removing the old sign-ins from this Mac") }
        }
    }

    private var moves: HeadroomMoves { model.headroom.moves }
}

/// The accounts that are still on this Mac while it has a hub.
struct HubWaitingAccounts: View {
    let move: HubMoveUi
    let onMove: () -> Void

    var body: some View {
        Section {
            if let problem = move.problem {
                Label {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Your accounts were not moved")
                        Text(HubMoveTexts.reason(problem, account: move.problemAccount))
                            .font(.callout)
                            .foregroundStyle(.quietInk)
                    }
                } icon: {
                    Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.orange)
                }
                .fixedSize(horizontal: false, vertical: true)
            }
            LabeledContent {
                if move.canStart { Button("Move to Hub…", action: onMove) }
            } label: {
                Text("Accounts on this Mac")
                Text(verbatim: move.waiting.map(\.name).formatted(.list(type: .and)))
            }
        } footer: {
            Text("These accounts wait until you move them or leave the hub. Headroom does not refresh them or use their spare resets.")
                .font(.callout)
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }
}

/// Which accounts go to the hub, and what happens to the others.
struct HubMoveChoice: View {
    let accounts: [WaitingAccountUi]
    let onClose: () -> Void
    @Environment(AppModel.self) private var model
    @State private var off: Set<String>
    @State private var asksToRemove = false

    /// - Parameter off: the accounts that stay behind at first.
    init(accounts: [WaitingAccountUi], off: Set<String> = [], onClose: @escaping () -> Void) {
        self.accounts = accounts
        self.onClose = onClose
        _off = State(initialValue: off)
    }

    var body: some View {
        HubStep(
            title: "Move accounts to your hub",
            detail: "The hub then refreshes them and looks after their spare resets for all your devices. It also gets their usage history. Headroom removes all accounts from this Mac."
        ) {
            VStack(alignment: .leading, spacing: 10) {
                ForEach(accounts, id: \.id) { account in
                    Toggle(isOn: isOn(account)) {
                        HStack(spacing: 8) {
                            ProviderBadge(provider: model.provider(id: account.providerId), size: 22)
                            Text(verbatim: account.name).lineLimit(1).truncationMode(.middle)
                        }
                    }
                    .toggleStyle(.checkbox)
                }
            }
            if !left.isEmpty {
                Label("Not on the hub, and also removed from this Mac: \(left.formatted(.list(type: .and))).", systemImage: "exclamationmark.triangle.fill")
                    .font(.callout)
                    .foregroundStyle(.alarmInk)
                    .fixedSize(horizontal: false, vertical: true)
            }
        } buttons: {
            Button("Cancel", role: .cancel, action: onClose)
                .keyboardShortcut(.cancelAction)
            Button("Move") { if left.isEmpty { move() } else { asksToRemove = true } }
                .keyboardShortcut(.defaultAction)
                .disabled(moving.isEmpty)
        }
        .confirmationDialog("Remove the other accounts?", isPresented: $asksToRemove) {
            Button("Move and Remove", role: .destructive, action: move)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("\(left.formatted(.list(type: .and))): Headroom signs out and forgets the usage history. To use them again, you must sign in on the hub.")
        }
    }

    private var moving: Set<String> { Set(accounts.map(\.id)).subtracting(off) }

    private var left: [String] { HubMoveUi.left(accounts, moving: moving) }

    private func isOn(_ account: WaitingAccountUi) -> Binding<Bool> {
        Binding(get: { !off.contains(account.id) }, set: { if $0 { off.remove(account.id) } else { off.insert(account.id) } })
    }

    private func move() {
        model.headroom.moves.start(accountIds: moving, handled: model.handledResets())
        onClose()
    }
}

/// The hub has the accounts, and what the user should know about some of them.
private struct HubMoveResult: View {
    let accounts: [MovedAccountUi]
    let onClose: () -> Void

    var body: some View {
        Section {
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Your hub has your accounts")
                    Text(verbatim: accounts.map(\.name).formatted(.list(type: .and)))
                        .font(.callout)
                        .foregroundStyle(.quietInk)
                }
            } icon: {
                Image(systemName: "checkmark.circle.fill").foregroundStyle(.green)
            }
            ForEach(Array(accounts.enumerated()), id: \.offset) { _, account in
                if let note = HubMoveTexts.note(account) {
                    LabeledContent {} label: {
                        Text(verbatim: account.name)
                        Text(note)
                    }
                }
            }
            HStack {
                Spacer()
                Button("Done", action: onClose).keyboardShortcut(.defaultAction)
            }
        }
        .fixedSize(horizontal: false, vertical: true)
    }
}

extension HubTrouble {
    /// What keeps a move from its end, or nil.
    static func move(_ move: HubMoveUi) -> HubTrouble? {
        guard let problem = move.problem else { return nil }
        switch move.step {
        case .asking:
            return HubTrouble(
                tone: .caution, title: "The move is not finished",
                detail: "\(HubMoveTexts.waiting(problem)) It may have your accounts already, so Headroom does not use them. Headroom asks again by itself.",
                main: .tryAgain, quiet: move.canGiveUp ? .giveUp : nil
            )
        case .removing:
            return HubTrouble(
                tone: .caution, title: "Old sign-ins are still on this Mac",
                detail: "Headroom does not use them any more, but it could not remove them. Unlock your Keychain, then try again.",
                main: .tryAgain
            )
        default: return nil
        }
    }

    /// A hub that nobody can ask may still have accounts of these providers.
    static func lost(_ providers: [String]) -> HubTrouble {
        HubTrouble(
            tone: .caution, title: "Headroom does not use some spare resets",
            detail: "You stopped waiting for a hub that may still use your accounts of \(providers.formatted(.list(type: .and))). Until it answers, Headroom leaves the resets of these providers alone.",
            main: .hubIsOff
        )
    }
}

enum HubMoveTexts {
    /// Why the accounts are still on this Mac.
    static func reason(_ problem: HubMoveProblem, account: String?) -> LocalizedStringResource {
        let name = account ?? String(localized: "An account")
        return switch problem {
        case .couldnotsave: "Headroom could not save where the move is. Check that your disk is not full, then try again."
        case .changed: "The accounts on this Mac have changed since you chose. Look at the list again, then move them."
        case .couldnotread: "\(name): Headroom could not read everything. Unlock your Keychain, then try again. If that does not help, sign in to the account again."
        case .unreachable: "The hub did not answer."
        case .incomplete: "Not everything arrived at the hub. Try again."
        case .busy: "\(name): the hub uses a spare reset right now. Try again in a few minutes."
        case .sametwice: "Two of the accounts are the same subscription. Move only one of them."
        case .otherlink: "\(name): a spare reset is not confirmed yet, and it needs the ZCode sign-in of this Mac. Leave the hub, check that reset, then connect and move again."
        case .notforthishub: "\(name): this hub cannot take it. Update the hub, then try again."
        case .toolate: "The hub waited too long and cancelled the move. Try again."
        default: "The hub did not say what became of the move. Try again."
        }
    }

    /// Why nobody knows yet who has the accounts.
    static func waiting(_ problem: HubMoveProblem) -> LocalizedStringResource {
        switch problem {
        case .unreachable: "Your hub does not answer."
        case .busy: "Your hub is busy with a spare reset."
        default: "Your hub does not say what became of the move."
        }
    }

    /// What is special about an account that the hub has now, if anything.
    static func note(_ account: MovedAccountUi) -> LocalizedStringKey? {
        if account.isUnsure {
            return "Your hub may have this account twice, so it does not use its spare resets. Look at your accounts in the dashboard."
        }
        if let link = account.keptLinks.first {
            return "Your hub had another sign-in to \(link == "cursor" ? "Cursor" : "ZCode"), and has kept its own."
        }
        return account.wasOnHub ? "Your hub had this account already, and has kept its own sign-in." : nil
    }
}
