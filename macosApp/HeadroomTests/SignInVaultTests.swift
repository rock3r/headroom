@testable import HeadroomApp
import Foundation
import Testing

/// All sign-ins in one Keychain item, so that macOS never asks about each one. Made-up values only.
struct SignInVaultTests {
    /// A Keychain in memory, which can refuse to give an item, as when the user chooses Deny.
    private final class FakeKeychain: KeychainItems, @unchecked Sendable {
        var items: [String: String] = [:]
        var refused: Set<String> = []
        var refusesWrites = false
        /// Each of these could be a question to the user.
        var reads: [String] = []

        func keys() -> [String] { items.keys.sorted() }

        func answer(for key: String) -> KeychainAnswer {
            guard let value = items[key] else { return .missing }
            reads.append(key)
            return refused.contains(key) ? .refused : .value(value)
        }

        func write(key: String, value: String) -> Bool {
            guard !refusesWrites else { return false }
            items[key] = value
            return true
        }

        func delete(key: String) -> Bool {
            items[key] = nil
            return true
        }
    }

    private let keychain = FakeKeychain()

    @Test func `many sign-ins are one item, read once`() {
        let first = SignInVault(keychain)
        for account in 1 ... 9 { #expect(first.write(key: "credential.\(account)", value: "made up \(account)")) }
        #expect(keychain.keys() == [SignInVault.item])

        keychain.reads = []
        let next = SignInVault(keychain)
        for account in 1 ... 9 { #expect(next.read(key: "credential.\(account)") == "made up \(account)") }
        #expect(next.read(key: "credential.other") == nil)
        #expect(keychain.reads == [SignInVault.item])
    }

    @Test func `a removed sign-in is gone after a restart`() {
        let vault = SignInVault(keychain)
        #expect(vault.write(key: "credential.a", value: "a"))
        #expect(vault.write(key: "credential.b", value: "b"))
        #expect(vault.delete(key: "credential.a"))
        #expect(vault.delete(key: "credential.never"))

        let next = SignInVault(keychain)
        #expect(next.read(key: "credential.a") == nil)
        #expect(next.read(key: "credential.b") == "b")
    }

    @Test func `sign-ins kept one by one move into the item`() {
        keychain.items = ["credential.a": "a", "revision.a": "3", "credential.b": "b"]

        let vault = SignInVault(keychain)

        #expect(vault.read(key: "credential.a") == "a")
        #expect(vault.read(key: "revision.a") == "3")
        #expect(vault.read(key: "credential.b") == "b")
        #expect(keychain.keys() == [SignInVault.item])
        #expect(SignInVault(keychain).read(key: "credential.b") == "b")
    }

    @Test func `an old sign-in the user does not allow stays where it is`() {
        keychain.items = ["credential.a": "a", "credential.b": "b"]
        keychain.refused = ["credential.a"]

        let vault = SignInVault(keychain)
        #expect(vault.read(key: "credential.a") == nil)
        #expect(vault.read(key: "credential.b") == "b")
        #expect(keychain.items["credential.a"] == "a")
        #expect(keychain.items["credential.b"] == nil)

        keychain.refused = []
        #expect(SignInVault(keychain).read(key: "credential.a") == "a")
    }

    @Test func `a sign-in that the user does not allow is not a missing one`() {
        keychain.items = ["credential.a": "a", "credential.b": "b"]
        keychain.refused = ["credential.a"]

        let vault = SignInVault(keychain)
        #expect(vault.isUnreadable(key: "credential.a"))
        #expect(!vault.isUnreadable(key: "credential.b"))
        #expect(!vault.isUnreadable(key: "credential.never"))

        // The user has changed their mind.
        keychain.refused = []
        #expect(!vault.isUnreadable(key: "credential.a"))
        #expect(vault.read(key: "credential.a") == "a")

        keychain.refused = [SignInVault.item]
        #expect(SignInVault(keychain).isUnreadable(key: "credential.a"))
    }

    @Test func `an old sign-in that is removed does not come back`() {
        keychain.items = ["credential.a": "a", "credential.b": "b"]
        keychain.refused = ["credential.a"]

        #expect(SignInVault(keychain).delete(key: "credential.a"))
        keychain.refused = []
        #expect(SignInVault(keychain).read(key: "credential.a") == nil)
    }

    @Test func `an old sign-in never replaces a newer one`() {
        #expect(SignInVault(keychain).write(key: "credential.a", value: "new"))
        keychain.items["credential.a"] = "old"

        #expect(SignInVault(keychain).read(key: "credential.a") == "new")
        #expect(keychain.keys() == [SignInVault.item])
    }

    @Test func `old sign-ins stay when they cannot be moved`() {
        keychain.items = ["credential.a": "a"]
        keychain.refusesWrites = true

        #expect(SignInVault(keychain).read(key: "credential.a") == "a")
        #expect(keychain.items == ["credential.a": "a"])
    }

    @Test func `a refused item asks once, and is never written over`() {
        #expect(SignInVault(keychain).write(key: "credential.a", value: "a"))
        let kept = keychain.items
        keychain.reads = []
        keychain.refused = [SignInVault.item]

        let vault = SignInVault(keychain)
        #expect(vault.read(key: "credential.a") == nil)
        #expect(vault.read(key: "credential.b") == nil)
        #expect(keychain.reads.count == 1)

        // A new sign-in is worth asking again for, and fails rather than losing the others.
        #expect(!vault.write(key: "credential.b", value: "b"))
        #expect(!vault.delete(key: "credential.a"))
        #expect(keychain.items == kept)

        keychain.refused = []
        #expect(vault.write(key: "credential.b", value: "b"))
        #expect(vault.read(key: "credential.a") == "a")
    }

    @Test func `an item that makes no sense is not written over`() {
        keychain.items = [SignInVault.item: "not a list of sign-ins"]

        let vault = SignInVault(keychain)
        #expect(vault.read(key: "credential.a") == nil)
        #expect(!vault.write(key: "credential.a", value: "a"))
        #expect(keychain.items == [SignInVault.item: "not a list of sign-ins"])
    }

    @Test func `a write that fails changes nothing`() {
        let vault = SignInVault(keychain)
        #expect(vault.write(key: "credential.a", value: "first"))
        keychain.refusesWrites = true

        #expect(!vault.write(key: "credential.a", value: "second"))
        #expect(!vault.delete(key: "credential.a"))
        #expect(vault.read(key: "credential.a") == "first")
    }

    @Test func `it works with the real Keychain`() {
        let real = LoginKeychain(service: "dev.sebastiano.headroom.tests.\(UUID().uuidString)")
        #expect(real.keys().isEmpty)
        #expect(real.write(key: "credential.old", value: "made up"))

        #expect(SignInVault(real).read(key: "credential.old") == "made up")
        #expect(real.keys() == [SignInVault.item])
        #expect(SignInVault(real).read(key: "credential.old") == "made up")

        #expect(real.delete(key: SignInVault.item))
        guard case .missing = real.answer(for: SignInVault.item) else {
            Issue.record("The item should be gone")
            return
        }
    }
}
