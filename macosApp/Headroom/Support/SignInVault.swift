import Foundation
import HeadroomKit
import Security

/// What the Keychain says about an item.
enum KeychainAnswer {
    case value(String)
    case missing
    /// It is there, but Headroom may not read it: the user chose Deny, or the Keychain is locked.
    case refused
}

protocol KeychainItems: Sendable {
    /// Finding the keys never asks the user anything. Reading a value can.
    func keys() -> [String]
    func answer(for key: String) -> KeychainAnswer
    func write(key: String, value: String) -> Bool
    func delete(key: String) -> Bool
}

/// The sign-ins, all in one Keychain item. macOS guards each item on its own, and can ask the user
/// about each one when the app's signature changes. With one item it asks once at most.
final class SignInVault: NSObject, SecureValueStore, @unchecked Sendable {
    static let item = "all"

    private enum Contents {
        case unread
        case known([String: String])
        /// Never written over, as that would lose every sign-in.
        case unreadable
    }

    private let keychain: any KeychainItems
    /// Held while macOS asks, so that everything else waits for the same answer.
    private let lock = NSLock()
    private var contents = Contents.unread
    /// The old items that Headroom may not read.
    private var refused: Set<String> = []

    init(_ keychain: any KeychainItems = LoginKeychain()) {
        self.keychain = keychain
    }

    func read(key: String) -> String? {
        lock.withLock {
            // Syncs read all the time: after a no, they do not ask again until Headroom restarts.
            if case .unread = contents { contents = load() }
            guard case let .known(values) = contents else { return nil }
            return values[key]
        }
    }

    /// The user is waiting for the answer, so it is worth asking again after a no.
    func isUnreadable(key: String) -> Bool {
        lock.withLock {
            if case let .known(values) = contents, values[key] != nil || !refused.contains(key) { return false }
            contents = load()
            guard case let .known(values) = contents else { return true }
            return values[key] == nil && refused.contains(key)
        }
    }

    func write(key: String, value: String) -> Bool {
        change { $0[key] = value }
    }

    func delete(key: String) -> Bool {
        guard change({ $0[key] = nil }) else { return false }
        // Otherwise the old item would come back at the next start.
        return lock.withLock {
            guard refused.contains(key) else { return true }
            guard keychain.delete(key: key) else { return false }
            refused.remove(key)
            return true
        }
    }

    private func change(_ edit: (inout [String: String]) -> Void) -> Bool {
        lock.withLock {
            // The user is signing in or out, so it is worth asking again after a no.
            if case .known = contents {} else { contents = load() }
            guard case let .known(old) = contents else { return false }
            var new = old
            edit(&new)
            guard new != old else { return true }
            guard save(new) else { return false }
            contents = .known(new)
            return true
        }
    }

    private func load() -> Contents {
        switch keychain.answer(for: Self.item) {
        case .refused: .unreadable
        case .missing: .known(withOldItems([:]))
        case let .value(text):
            if let values = try? JSONDecoder().decode([String: String].self, from: Data(text.utf8)) {
                .known(withOldItems(values))
            } else {
                .unreadable
            }
        }
    }

    /// Early builds kept each sign-in in an item of its own. Those move here, and one that cannot be
    /// read stays for the next time.
    private func withOldItems(_ values: [String: String]) -> [String: String] {
        refused = []
        let keys = keychain.keys().filter { $0 != Self.item }
        guard !keys.isEmpty else { return values }
        var all = values
        var moved: [String] = []
        for key in keys {
            if all[key] == nil {
                guard case let .value(value) = keychain.answer(for: key) else {
                    refused.insert(key)
                    continue
                }
                all[key] = value
            }
            moved.append(key)
        }
        if all == values || save(all) { moved.forEach { _ = keychain.delete(key: $0) } }
        return all
    }

    private func save(_ values: [String: String]) -> Bool {
        guard let data = try? JSONEncoder().encode(values) else { return false }
        return keychain.write(key: Self.item, value: String(decoding: data, as: UTF8.self))
    }
}

/// The items of one service in the user's login Keychain.
struct LoginKeychain: KeychainItems {
    var service = "dev.sebastiano.headroom.credentials"

    func keys() -> [String] {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecMatchLimit as String: kSecMatchLimitAll,
            kSecReturnAttributes as String: true,
        ]
        var result: CFTypeRef?
        guard SecItemCopyMatching(query as CFDictionary, &result) == errSecSuccess else { return [] }
        return (result as? [[String: Any]] ?? []).compactMap { $0[kSecAttrAccount as String] as? String }
    }

    func answer(for key: String) -> KeychainAnswer {
        let query: [String: Any] = [
            kSecClass as String: kSecClassGenericPassword,
            kSecAttrService as String: service,
            kSecAttrAccount as String: key,
            kSecMatchLimit as String: kSecMatchLimitOne,
            kSecReturnData as String: true,
        ]
        var result: CFTypeRef?
        switch SecItemCopyMatching(query as CFDictionary, &result) {
        case errSecSuccess: return (result as? Data).flatMap { String(data: $0, encoding: .utf8) }.map(KeychainAnswer.value) ?? .refused
        case errSecItemNotFound: return .missing
        default: return .refused
        }
    }

    func write(key: String, value: String) -> Bool { KeychainStore(service: service).write(key: key, value: value) }

    func delete(key: String) -> Bool { KeychainStore(service: service).delete(key: key) }
}
