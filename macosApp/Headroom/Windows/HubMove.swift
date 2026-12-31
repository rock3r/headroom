import HeadroomKit
import SwiftUI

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
        if move.isDone { HubMoveResult(move: move, onClose: moves.forgetResult) }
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
        } else if move.step != .none {
            HubStep(
                title: "Moving your accounts to the hub",
                detail: "Headroom does not refresh them in the meantime. If you quit Headroom now, it continues or cancels the move when you open it again."
            ) {
                HubMoveRows(rows: move.moving.map { HubMoveRow(providerId: $0.providerId, name: $0.name) })
                WaitingLine(text: waiting)
            } buttons: {
                Button("Cancel", role: .cancel, action: moves.cancel)
                    .keyboardShortcut(.cancelAction)
                    .disabled(!move.canCancel)
            }
        }
    }

    private var waiting: LocalizedStringKey {
        switch move.step {
        case .sending: "Sending the accounts"
        case .removing: "Removing the old sign-ins from this Mac"
        default: "Waiting for the hub to take them over"
        }
    }

    private var moves: HeadroomMoves { model.headroom.moves }
}

/// The accounts that are still on this Mac while it has a hub.
struct HubWaitingAccounts: View {
    let move: HubMoveUi
    let onMove: () -> Void
    @Environment(AppModel.self) private var model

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
            group("Not on your hub yet", onHub: false)
            group("Already on your hub", onHub: true)
            if move.canStart {
                VStack(alignment: .leading, spacing: 10) {
                    Text(outcome)
                        .fixedSize(horizontal: false, vertical: true)
                    HStack {
                        Spacer()
                        if move.isAllOnHub {
                            Button("Remove From This Mac", action: remove)
                        } else {
                            Button(move.isMixed ? "Move and Remove…" : "Move to Hub…", action: onMove)
                        }
                    }
                }
            }
        } header: {
            Text("Accounts on this Mac")
        } footer: {
            Text("Paused while this Mac uses a hub. Headroom does not refresh them or use their spare resets.")
                .font(.callout)
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
    }

    /// What the button does. It stands next to it.
    private var outcome: LocalizedStringKey {
        if move.isMixed {
            "Your hub gets the new accounts that you choose, and the usage history. Headroom then removes all accounts from this Mac."
        } else if move.isAllOnHub {
            "Headroom adds their usage history to the hub, then removes them from this Mac. You still see them through the hub."
        } else {
            "Your hub gets the accounts that you choose, with their usage history. Headroom then removes all accounts from this Mac."
        }
    }

    @ViewBuilder private func group(_ title: LocalizedStringKey, onHub: Bool) -> some View {
        let accounts = move.waiting.filter { $0.isOnHub == onHub }
        if !accounts.isEmpty {
            VStack(alignment: .leading, spacing: 8) {
                Text(title).font(.callout).foregroundStyle(.quietInk).accessibilityAddTraits(.isHeader)
                ForEach(accounts, id: \.id) { account in
                    HStack(spacing: 8) {
                        ProviderBadge(provider: model.provider(id: account.providerId), size: 22)
                        Text(verbatim: account.name).lineLimit(1).truncationMode(.middle)
                    }
                }
            }
        }
    }

    /// The hub keeps its own sign-ins, so a move only gives it the history.
    private func remove() {
        model.headroom.moves.start(accountIds: Set(move.waiting.map(\.id)), handled: model.handledResets())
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
                ForEach(accounts.filter { !$0.isOnHub }, id: \.id) { account in
                    Toggle(isOn: isOn(account)) {
                        HStack(spacing: 8) {
                            ProviderBadge(provider: model.provider(id: account.providerId), size: 22)
                            Text(verbatim: account.name).lineLimit(1).truncationMode(.middle)
                        }
                    }
                    .toggleStyle(.checkbox)
                }
            }
            if accounts.contains(where: \.isOnHub) {
                Text("Already on your hub: \(HubMoveUi.names(accounts, onHub: true)). Headroom also removes them from this Mac, and adds their usage history to the hub.")
                    .font(.callout)
                    .foregroundStyle(.quietInk)
                    .fixedSize(horizontal: false, vertical: true)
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

/// How the move ended. After it, the user is back on the page of the hub.
private struct HubMoveResult: View {
    let move: HubMoveUi
    let onClose: () -> Void

    var body: some View {
        HubStep(
            title: move.hadHubAll ? "Accounts removed from this Mac" : "Your hub has your accounts",
            detail: move.hadHubAll
                ? "You still see them through your hub. It now has the usage history from this Mac too."
                : "You now see them on this Mac through your hub. It also has their usage history."
        ) {
            HubMoveRows(rows: move.moved.map { account in
                HubMoveRow(providerId: account.providerId, name: account.name, note: HubMoveTexts.note(account, in: move), isDone: !account.isUnsure)
            })
        } buttons: {
            Button("Done", action: onClose).keyboardShortcut(.defaultAction)
        }
    }
}

/// An account of the move. The progress and the result show the same rows.
private struct HubMoveRow {
    let providerId: String
    let name: String
    var note: LocalizedStringKey?
    var isDone = false
}

private struct HubMoveRows: View {
    let rows: [HubMoveRow]
    @Environment(AppModel.self) private var model

    var body: some View {
        VStack(alignment: .leading, spacing: 8) {
            ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
                HStack(spacing: 8) {
                    ProviderBadge(provider: model.provider(id: row.providerId), size: 22)
                    VStack(alignment: .leading, spacing: 1) {
                        Text(verbatim: row.name).lineLimit(1).truncationMode(.middle)
                        if let note = row.note {
                            Text(note)
                                .font(.callout)
                                .foregroundStyle(.quietInk)
                                .fixedSize(horizontal: false, vertical: true)
                        }
                    }
                    Spacer(minLength: 0)
                    // The title says it already.
                    if row.isDone { Image(systemName: "checkmark").foregroundStyle(.green).accessibilityHidden(true) }
                }
                .accessibilityElement(children: .combine)
            }
        }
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

    /// What the result says about one of its accounts, if anything.
    static func note(_ account: MovedAccountUi, in move: HubMoveUi) -> LocalizedStringKey? {
        note(account) ?? (account.wasOnHub && !move.hadHubAll ? "Already on your hub" : nil)
    }

    /// What is special about an account that the hub has now, if anything.
    static func note(_ account: MovedAccountUi) -> LocalizedStringKey? {
        if account.isUnsure {
            return "Your hub may have this account twice, so it does not use its spare resets. Look at your accounts in the dashboard."
        }
        if let link = account.keptLinks.first {
            return "Your hub had another sign-in to \(link == "cursor" ? "Cursor" : "ZCode"), and has kept its own."
        }
        return nil
    }
}
