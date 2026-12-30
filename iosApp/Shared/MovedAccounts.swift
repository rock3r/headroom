import Foundation

/// The IDs that accounts got on the user's hub, by the ones they had on this device. A widget keeps
/// the IDs of the accounts that the user chose, and the app cannot change them.
struct MovedAccounts: Codable, Equatable {
    var newIds: [String: String] = [:]

    /// An account can move again, so the IDs of an earlier move lead to the newest ones.
    func adding(_ ids: [String: String]) -> Self {
        Self(newIds: newIds.mapValues { ids[$0] ?? $0 }.merging(ids) { $1 })
    }

    func current(_ id: String) -> String { newIds[id] ?? id }

    /// Two old accounts can be one on the hub.
    func current(_ ids: [String]) -> [String] {
        var seen: Set<String> = []
        return ids.map(current).filter { seen.insert($0).inserted }
    }

    private static var file: URL? { AppGroup.container?.appending(path: "moved-accounts.json") }

    static func load() -> Self {
        guard let file, let data = try? Data(contentsOf: file) else { return Self() }
        return (try? JSONDecoder().decode(Self.self, from: data)) ?? Self()
    }

    static func add(_ ids: [String: String]) {
        let before = load()
        let after = before.adding(ids)
        guard after != before, let file, let data = try? JSONEncoder().encode(after) else { return }
        try? data.write(to: file, options: .atomic)
    }
}
