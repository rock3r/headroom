import Foundation
@testable import HeadroomApp
import Testing

/// New versions of Headroom: when the panel offers one, and which builds look for them at all.
@Suite("Updates")
@MainActor
struct UpdatesTests {
    private final class FakeUpdater: Updater {
        var onEvent: (UpdateEvent) -> Void = { _ in }
        var lastChecked: Date?
        var checksByItself = true
        var installsByItself = false
        private(set) var checks = 0

        func check() { checks += 1 }
    }

    @Test func aFoundVersionWaitsUntilTheUserSeesIt() {
        let updater = FakeUpdater()
        let updates = Updates(updater: updater)
        #expect(updates.waiting == nil)
        updater.onEvent(.found(version: "1.6.0"))
        #expect(updates.waiting == "1.6.0")
        updater.onEvent(.seen)
        #expect(updates.waiting == nil)
    }

    @Test func aFinishedCheckShowsItsTime() {
        let updater = FakeUpdater()
        let updates = Updates(updater: updater)
        #expect(updates.lastChecked == nil)
        updates.check()
        #expect(updater.checks == 1)
        let time = Date(timeIntervalSince1970: 1_800_000_000)
        updater.lastChecked = time
        updater.onEvent(.checked)
        #expect(updates.lastChecked == time)
    }

    @Test func theSwitchesReachTheUpdater() {
        let updater = FakeUpdater()
        let updates = Updates(updater: updater)
        #expect(updates.checksByItself)
        #expect(!updates.installsByItself)
        updates.installsByItself = true
        #expect(updater.installsByItself)
        updates.checksByItself = false
        #expect(!updater.checksByItself)
    }

    /// Without its key Sparkle cannot tell a real update from a forged one.
    @Test(arguments: [(nil, false), ("", false), ("c29tZSBrZXk=", true)] as [(String?, Bool)])
    func onlyABuildWithAKeyCanUpdate(_ key: String?, _ expected: Bool) {
        #expect(Updates.canUpdate(publicKey: key) == expected)
    }

    @Test func aDebugBuildNeverUpdatesItself() {
        #expect(LaunchMode.normal.surroundings.updates() == nil)
    }

    @Test func aCritiqueOnlyPretendsToCheck() throws {
        let updates = try #require(LaunchMode.critique(hubMoment: nil).surroundings.updates())
        #expect(updates.waiting == nil)
        #expect(updates.lastChecked == nil)
        updates.check()
        #expect(updates.lastChecked != nil)
        #expect(updates.waiting == nil)
    }

    @Test func theLicencesNameSparkle() throws {
        let licences = try #require(Licences.forTheMac())
        let sparkle = try #require(licences.libraries.first { $0.name == "Sparkle" })
        let text = try #require(sparkle.licenses.first.flatMap { licences.licenses[$0]?.content })
        #expect(text.contains("Permission is hereby granted"))
    }
}
