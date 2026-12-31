import HeadroomKit
import SwiftUI

/// Which accounts go to the hub, and what happens to the others.
struct HubMoveChoice: View {
    let accounts: [WaitingAccountUi]
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    /// The accounts that stay behind.
    @State private var off: Set<String> = []
    @State private var asksToRemove = false

    var body: some View {
        NavigationStack {
            Form {
                Section {
                    ForEach(accounts.filter { !$0.isOnHub }, id: \.id) { account in
                        Toggle(isOn: isOn(account)) {
                            HStack(spacing: 10) {
                                ProviderAvatar(provider: model.provider(id: account.providerId), size: 28)
                                Text(verbatim: account.name)
                            }
                        }
                    }
                } header: {
                    Text("The hub then refreshes them and looks after their spare resets for all your devices. It also gets their usage history. Headroom removes all accounts from this device.")
                        .alloFont(.subheadline)
                        .textCase(nil)
                        .padding(.bottom, 8)
                }
                if accounts.contains(where: \.isOnHub) {
                    Section {
                        Text("Already on your hub: \(HubMoveUi.names(accounts, onHub: true)). Headroom also removes them from this device, and adds their usage history to the hub.")
                            .alloFont(.subheadline)
                            .foregroundStyle(.secondary)
                    }
                }
                if !left.isEmpty {
                    Section {
                        HubWarning(text: "Not on the hub, and also removed from this device: \(left.formatted(.list(type: .and))).")
                    }
                }
            }
            .navigationTitle("Move to hub")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Move") { if left.isEmpty { move() } else { asksToRemove = true } }
                        .disabled(moving.isEmpty)
                        .confirmationDialog("Remove the other accounts?", isPresented: $asksToRemove, titleVisibility: .visible) {
                            Button("Move and remove", role: .destructive, action: move)
                        } message: {
                            Text("\(left.formatted(.list(type: .and))): Headroom signs out and forgets the usage history. To use them again, you must sign in on the hub.")
                        }
                }
            }
        }
    }

    private var moving: Set<String> { Set(accounts.map(\.id)).subtracting(off) }

    private var left: [String] { HubMoveUi.left(accounts, moving: moving) }

    private func isOn(_ account: WaitingAccountUi) -> Binding<Bool> {
        Binding(get: { !off.contains(account.id) }, set: { if $0 { off.remove(account.id) } else { off.insert(account.id) } })
    }

    private func move() {
        // Headroom uses no resets by itself on iOS, so there are none that it has handled.
        model.headroom.moves.start(accountIds: moving, handled: [])
        dismiss()
    }
}
