import HeadroomKit
import SwiftUI

/// Everything that a move has to say, above the page of the hub.
struct HubMoveStatus: View {
    let move: HubMoveUi
    let ask: (HubQuestion) -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        progress
        if move.isDone { HubMoveResult(move: move, onClose: moves.forgetResult) }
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
        } else if move.step != .none {
            Section {
                HubStepTitle(
                    title: "Moving your accounts to the hub",
                    detail: "Headroom does not refresh them in the meantime. If you close Headroom now, it continues or cancels the move when you open it again."
                )
                HubMoveRows(rows: move.moving.map { HubMoveRow(providerId: $0.providerId, name: $0.name) })
                HubWaitingLine(text: waiting)
                if move.canCancel { Button("Cancel", role: .cancel, action: moves.cancel) }
            }
        }
    }

    private var waiting: LocalizedStringKey {
        switch move.step {
        case .sending: "Sending the accounts"
        case .removing: "Removing the old sign-ins from this device"
        default: "Waiting for the hub to take them over"
        }
    }

    private var moves: HeadroomMoves { model.headroom.moves }
}

/// How the move ended. After it, the user is back on the page of the hub.
private struct HubMoveResult: View {
    let move: HubMoveUi
    let onClose: () -> Void

    var body: some View {
        Section {
            if move.hadHubAll {
                HubStepTitle(
                    title: "Accounts removed from this device",
                    detail: "You still see them through your hub. It now has the usage history from this device too."
                )
            } else {
                HubStepTitle(
                    title: "Your hub has your accounts",
                    detail: "You now see them on this device through your hub. It also has their usage history."
                )
            }
            HubMoveRows(rows: move.moved.map { account in
                HubMoveRow(providerId: account.providerId, name: account.name, note: HubMoveTexts.note(account, in: move), isDone: !account.isUnsure)
            })
            Button("Done", action: onClose)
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
        ForEach(Array(rows.enumerated()), id: \.offset) { _, row in
            HStack(spacing: 10) {
                ProviderAvatar(provider: model.provider(id: row.providerId), size: 28)
                VStack(alignment: .leading, spacing: 2) {
                    Text(verbatim: row.name)
                    if let note = row.note { Text(note).alloFont(.footnote).foregroundStyle(.secondary) }
                }
                Spacer(minLength: 0)
                // The title says it already.
                if row.isDone { Image(systemName: "checkmark").foregroundStyle(.green).accessibilityHidden(true) }
            }
            .accessibilityElement(children: .combine)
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
