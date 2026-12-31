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
            Text(verbatim: HubMoveUi.names(move.waiting, onHub: move.isAllOnHub))
            if !move.isAllOnHub, move.waiting.contains(where: \.isOnHub) {
                Text("Already on your hub: \(HubMoveUi.names(move.waiting, onHub: true)).")
                    .alloFont(.subheadline)
                    .foregroundStyle(.secondary)
            }
            if move.canStart {
                if move.isAllOnHub {
                    Button("Remove from this device", systemImage: "iphone.slash", action: remove)
                } else {
                    Button("Move to hub", systemImage: "arrow.up.forward.app", action: onMove)
                }
            }
        } header: {
            Text("Accounts on this device")
        } footer: {
            Text(move.isAllOnHub
                ? "Your hub already has these accounts. Headroom adds their usage history to the hub, removes them from this device, and shows them from the hub."
                : "These accounts wait until you move them or leave the hub. Headroom does not refresh them or use their spare resets.")
                .alloFont(.footnote)
        }
    }

    /// The hub keeps its own sign-ins, so a move only gives it the history.
    private func remove() {
        model.headroom.moves.start(accountIds: Set(move.waiting.map(\.id)), handled: [])
    }
}
