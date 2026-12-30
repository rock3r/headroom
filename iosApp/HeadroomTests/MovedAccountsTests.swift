import Foundation
import Testing
@testable import HeadroomApp

struct MovedAccountsTests {
    @Test func `a widget finds an account that moved to the hub`() {
        let moved = MovedAccounts().adding(["old": "hub"])
        #expect(moved.current("old") == "hub")
        #expect(moved.current("other") == "other")
    }

    @Test func `the IDs of an earlier move lead to the newest ones`() {
        let moved = MovedAccounts().adding(["a": "b"]).adding(["b": "c"])
        #expect(moved.current("a") == "c")
        #expect(moved.current("b") == "c")
    }

    @Test func `two old accounts that are one on the hub show once and keep their place`() {
        let moved = MovedAccounts().adding(["a": "x", "b": "x"])
        #expect(moved.current(["a", "c", "b"]) == ["x", "c"])
    }

    @Test @MainActor func `the files of this device are in no backup`() throws {
        let support = FileManager.default.temporaryDirectory.appending(path: UUID().uuidString, directoryHint: .isDirectory)
        defer { try? FileManager.default.removeItem(at: support) }
        let directory = AppModel.deviceDirectory(in: support)
        let fresh = URL(filePath: directory.path(percentEncoded: false), directoryHint: .isDirectory)
        #expect(try fresh.resourceValues(forKeys: [.isExcludedFromBackupKey]).isExcludedFromBackup == true)
    }
}
