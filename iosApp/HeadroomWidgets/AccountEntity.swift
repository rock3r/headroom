import AppIntents

/// An account a widget can show, from the snapshot the app wrote.
struct AccountEntity: AppEntity {
    let id: String
    let name: String

    static let typeDisplayRepresentation: TypeDisplayRepresentation = "Account"
    static let defaultQuery = AccountQuery()

    var displayRepresentation: DisplayRepresentation {
        DisplayRepresentation(title: "\(name)")
    }
}

struct AccountQuery: EntityQuery {
    func entities(for identifiers: [AccountEntity.ID]) async throws -> [AccountEntity] {
        let accounts = WidgetSnapshot.load().accounts
        let moved = MovedAccounts.load()
        return identifiers.compactMap { id in
            // The widget knows a moved account by its old ID, so the answer has that one too.
            accounts.first { $0.id == moved.current(id) }.map { AccountEntity(id: id, name: $0.name) }
        }
    }

    func suggestedEntities() async throws -> [AccountEntity] {
        WidgetSnapshot.load().accounts.map { AccountEntity(id: $0.id, name: $0.name) }
    }
}
