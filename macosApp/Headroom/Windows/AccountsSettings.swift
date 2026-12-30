import HeadroomKit
import SwiftUI

/// The signed-in accounts, always in the user's own order: drag to reorder, and rename, sign in
/// again or remove from the row's menu.
struct AccountsSettings: View {
    let onAdd: () -> Void
    let onSignIn: (AccountUi) -> Void
    @Environment(AppModel.self) private var model
    @State private var renaming: AccountUi?
    @State private var nickname = ""
    @State private var removing: AccountUi?

    var body: some View {
        VStack(spacing: 0) {
            if ordered.isEmpty { empty } else { list }
            Divider()
            HStack {
                if model.isHub || ordered.count > 1 {
                    Text(model.isHub ? "These accounts are on your hub." : "Drag the accounts to change their order.")
                        .font(.callout)
                        .foregroundStyle(.quietInk)
                }
                Spacer()
                Button(!model.signsInHere ? "Add in Dashboard…" : "Add Account…", action: onAdd)
            }
            .padding(14)
        }
        .frame(height: height)
        .alert("Name", isPresented: isPresented($renaming), presenting: renaming) { account in
            TextField(account.providerName, text: $nickname)
            Button("Save") { rename(account) }
                .keyboardShortcut(.defaultAction)
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text("Leave it empty to use the provider name.")
        }
        .confirmationDialog(removalTitle, isPresented: isPresented($removing), presenting: removing) { account in
            Button("Remove", role: .destructive) { remove(account) }
            Button("Cancel", role: .cancel) {}
        } message: { _ in
            Text(model.isHub
                ? "Your hub deletes its sign-in and its usage history, for all your devices. You can't undo this. Your subscription does not change."
                : "Headroom deletes its sign-in and its usage history from this Mac. You can't undo this. Your subscription does not change.")
        }
    }

    private var height: Double {
        ordered.isEmpty ? 260 : min(max(Double(ordered.count) * 52 + 76, 260), 480)
    }

    private var empty: some View {
        ContentUnavailableView {
            Label("No accounts yet", systemImage: "person.crop.circle.badge.plus")
        } description: {
            Text(!model.signsInHere ? "Add your subscriptions in the hub's dashboard." : "Add your subscriptions to see your own limits.")
        }
        .frame(maxHeight: .infinity)
    }

    private var list: some View {
        List {
            ForEach(ordered) { account in
                AccountSettingsRow(
                    account: account,
                    details: details(account),
                    onMoveUp: index(of: account) > 0 ? { move(account, to: index(of: account) - 1) } : nil,
                    onMoveDown: index(of: account) < ordered.count - 1 ? { move(account, to: index(of: account) + 1) } : nil,
                    onSignIn: { onSignIn(account) },
                    onRename: { startRenaming(account) },
                    onRemove: { removing = account }
                )
            }
            .onMove(perform: move)
        }
        .listStyle(.inset)
        .alternatingRowBackgrounds(.disabled)
    }

    /// The real accounts in the user's own order, whatever the panel is sorted by.
    private var ordered: [AccountUi] {
        guard let overview = model.overview, !overview.isDemo else { return [] }
        let byId = Dictionary(uniqueKeysWithValues: overview.accounts.map { ($0.id, $0) })
        return overview.yourOrder.compactMap { byId[$0] }
    }

    /// "sam@example.com · Max", after the provider when the account has a name of its own.
    private func details(_ account: AccountUi) -> String {
        var parts = [account.label]
        if let plan = account.plan, plan != account.title { parts.append(plan) }
        if account.title != account.providerName { parts.insert(account.providerName, at: 0) }
        return parts.filter { !$0.isEmpty }.joined(separator: " · ")
    }

    // MARK: Order

    private func index(of account: AccountUi) -> Int {
        ordered.firstIndex { $0.id == account.id } ?? 0
    }

    private func move(from source: IndexSet, to destination: Int) {
        var ids = ordered.map(\.id)
        ids.move(fromOffsets: source, toOffset: destination)
        model.headroom.accounts.reorder(orderedIds: ids)
    }

    /// Moves `account` to `position`, and says where it is now, for VoiceOver's actions.
    private func move(_ account: AccountUi, to position: Int) {
        var ids = ordered.map(\.id)
        guard let from = ids.firstIndex(of: account.id) else { return }
        let to = min(max(position, 0), ids.count - 1)
        guard to != from else { return }
        ids.remove(at: from)
        ids.insert(account.id, at: to)
        model.headroom.accounts.reorder(orderedIds: ids)
        AccessibilityNotification.Announcement(String(localized: "\(account.title) moved to position \(to + 1) of \(ids.count)")).post()
    }

    // MARK: Name and removal

    private func startRenaming(_ account: AccountUi) {
        // Without a name of its own, the title is the provider's name: start from an empty field.
        nickname = account.title == account.providerName ? "" : account.title
        renaming = account
    }

    private func rename(_ account: AccountUi) {
        model.headroom.accounts.rename(accountId: account.id, nickname: nickname)
    }

    private var removalTitle: String {
        removing.map { String(localized: "Remove \($0.title)?") } ?? ""
    }

    private func remove(_ account: AccountUi) {
        model.headroom.accounts.remove(accountId: account.id)
    }

    private func isPresented(_ account: Binding<AccountUi?>) -> Binding<Bool> {
        Binding(get: { account.wrappedValue != nil }, set: { if !$0 { account.wrappedValue = nil } })
    }
}

private struct AccountSettingsRow: View {
    let account: AccountUi
    let details: String
    /// Nil at the end of the list.
    let onMoveUp: (() -> Void)?
    let onMoveDown: (() -> Void)?
    let onSignIn: () -> Void
    let onRename: () -> Void
    let onRemove: () -> Void
    @Environment(AppModel.self) private var model

    var body: some View {
        HStack(spacing: 12) {
            ProviderBadge(provider: model.provider(id: account.providerId), size: 32)
            VStack(alignment: .leading, spacing: 1) {
                Text(account.title)
                    .lineLimit(1)
                Text(details)
                    .font(.callout)
                    .foregroundStyle(.quietInk)
                    .lineLimit(1)
                    .truncationMode(.middle)
                    .help(details)
            }
            Spacer(minLength: 8)
            if account.signInExpired {
                Button(signInTitle, action: onSignIn)
            }
            Menu {
                actions
            } label: {
                Label("Actions for \(account.title)", systemImage: "ellipsis.circle")
                    .labelStyle(.iconOnly)
                    .frame(width: 28, height: 28)
                    .contentShape(.rect)
            }
            .menuStyle(.button)
            .buttonStyle(.plain)
            .menuIndicator(.hidden)
            .fixedSize()
        }
        .padding(.vertical, 6)
        .contentShape(.rect)
        .contextMenu { actions }
        .accessibilityActions {
            if let onMoveUp { Button("Move Up", action: onMoveUp) }
            if let onMoveDown { Button("Move Down", action: onMoveDown) }
        }
    }

    private var signInTitle: LocalizedStringKey {
        account.usesApiKey ? "Replace API key" : "Sign in again"
    }

    @ViewBuilder
    private var actions: some View {
        Button("Move Up", systemImage: "arrow.up") { onMoveUp?() }
            .disabled(onMoveUp == nil)
        Button("Move Down", systemImage: "arrow.down") { onMoveDown?() }
            .disabled(onMoveDown == nil)
        Divider()
        Button("Rename…", systemImage: "pencil", action: onRename)
        Button(signInTitle, systemImage: "person.badge.key", action: onSignIn)
        Divider()
        Button("Remove…", systemImage: "trash", role: .destructive, action: onRemove)
    }
}
