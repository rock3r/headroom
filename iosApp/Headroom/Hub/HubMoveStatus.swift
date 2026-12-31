import HeadroomKit
import SwiftUI

/// Everything that a move has to say, above the page of the hub.
struct HubMoveStatus: View {
    let move: HubMoveUi
    let ask: (HubQuestion) -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        progress
        if move.step == .none, !move.moved.isEmpty, move.moved != model.seenMove {
            HubMoveResult(accounts: move.moved) { model.seenMove = move.moved }
        }
        if !move.lostProviders.isEmpty {
            HubTroubleSection(trouble: .lost(move.lostProviders)) { _ in ask(.isOffForGood) }
        }
    }

    @ViewBuilder
    private var progress: some View {
        if let trouble = HubTrouble.move(move) {
            HubTroubleSection(trouble: trouble) { action in
                if action == .giveUp { ask(.giveUp) } else { moves.tryAgain() }
            }
        } else if move.isUnderway {
            Section {
                HubStepTitle(
                    title: "Moving your accounts to the hub",
                    detail: "Headroom does not refresh them in the meantime. If you close Headroom now, it continues or cancels the move when you open it again."
                )
                HubWaitingLine(text: move.step == .sending ? "Sending the accounts" : "Waiting for the hub to take them over")
                if move.canCancel { Button("Cancel", role: .cancel, action: moves.cancel) }
            }
        } else if move.step == .removing {
            Section { HubWaitingLine(text: "Removing the old sign-ins from this device") }
        }
    }

    private var moves: HeadroomMoves { model.headroom.moves }
}

/// The hub has the accounts, and what the user should know about some of them.
private struct HubMoveResult: View {
    let accounts: [MovedAccountUi]
    let onClose: () -> Void

    var body: some View {
        Section {
            Label {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Your hub has your accounts").alloFont(.headline)
                    Text(verbatim: accounts.map(\.name).formatted(.list(type: .and)))
                        .alloFont(.subheadline)
                        .foregroundStyle(.secondary)
                    if let known = HubMoveTexts.known(accounts) {
                        Text(known).alloFont(.subheadline).foregroundStyle(.secondary)
                    }
                }
            } icon: {
                Image(systemName: "checkmark.circle.fill").foregroundStyle(.green)
            }
            ForEach(Array(accounts.enumerated()), id: \.offset) { _, account in
                if let note = HubMoveTexts.note(account) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(verbatim: account.name)
                        Text(note).alloFont(.subheadline).foregroundStyle(.secondary)
                    }
                }
            }
            Button("Done", action: onClose)
        }
    }
}

/// The accounts that are still on this device while it has a hub.
struct HubWaitingAccounts: View {
    let move: HubMoveUi
    let onMove: () -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        Section {
            if let problem = move.problem {
                HubWarning(text: "Your accounts were not moved. \(HubMoveTexts.reason(problem, account: move.problemAccount))")
            }
            group("Not on your hub yet", onHub: false)
            group("Already on your hub", onHub: true)
            if move.canStart {
                if move.isAllOnHub {
                    Button("Remove from this device", systemImage: "iphone.slash", action: remove)
                } else {
                    Button(move.isMixed ? "Move and remove" : "Move to hub", systemImage: "arrow.up.forward.app", action: onMove)
                }
            }
        } header: {
            VStack(alignment: .leading, spacing: 4) {
                Text("Accounts on this device")
                Text("Paused while this device uses a hub. Headroom does not refresh them or use their spare resets.")
                    .alloFont(.footnote)
                    .textCase(nil)
            }
        } footer: {
            if move.canStart { Text(outcome).alloFont(.footnote) }
        }
    }

    /// What the button does. It stands next to it.
    private var outcome: LocalizedStringKey {
        if move.isMixed {
            "Your hub gets the new accounts that you choose, and the usage history. Headroom then removes all accounts from this device."
        } else if move.isAllOnHub {
            "Headroom adds their usage history to the hub, then removes them from this device. You still see them through the hub."
        } else {
            "Your hub gets the accounts that you choose, with their usage history. Headroom then removes all accounts from this device."
        }
    }

    @ViewBuilder private func group(_ title: LocalizedStringKey, onHub: Bool) -> some View {
        let accounts = move.waiting.filter { $0.isOnHub == onHub }
        if !accounts.isEmpty {
            VStack(alignment: .leading, spacing: 12) {
                Text(title).alloFont(.subheadline).foregroundStyle(.secondary).accessibilityAddTraits(.isHeader)
                ForEach(accounts, id: \.id) { account in
                    HStack(spacing: 10) {
                        ProviderAvatar(provider: model.provider(id: account.providerId), size: 28)
                        Text(verbatim: account.name)
                    }
                }
            }
            .padding(.vertical, 4)
        }
    }

    /// The hub keeps its own sign-ins, so a move only gives it the history.
    private func remove() {
        model.headroom.moves.start(accountIds: Set(move.waiting.map(\.id)), handled: [])
    }
}
