import AppKit
import Foundation
import HeadroomKit
@testable import HeadroomApp
import Testing

/// `--critique`: made-up accounts, no effect outside the app, and a panel that stays.
@Suite("Critique mode", .serialized)
@MainActor
struct CritiqueTests {
    // MARK: The argument

    @Test func onlyTheArgumentTurnsItOn() {
        #expect(LaunchMode(arguments: ["/Applications/Headroom.app/Contents/MacOS/Headroom"]) == .normal)
        #expect(LaunchMode(arguments: ["Headroom", "--critique"]) == .critique(hubMoment: nil))
        #expect(LaunchMode(arguments: ["Headroom", "-introduced", "NO", "--critique"]) == .critique(hubMoment: nil))
        #expect(LaunchMode(arguments: ["Headroom", "critique"]) == .normal)
        #expect(LaunchMode(arguments: ["Headroom", "--critique=no"]) == .normal)
        // The path of the app is no argument.
        #expect(LaunchMode(arguments: ["--critique"]) == .normal)
    }

    @Test func aHubMomentOpensTheHubPage() async throws {
        #expect(LaunchMode(arguments: ["Headroom", "--critique", "--hub=pairing-link-expired"]) == .critique(hubMoment: "pairing-link-expired"))
        #expect(LaunchMode(arguments: ["Headroom", "--hub=pairing-link-expired"]) == .normal)
        let surroundings = LaunchMode.critique(hubMoment: "pairing-link-expired").surroundings
        #expect(surroundings.opensAtLaunch == .hub(link: nil))
        let model = surroundings.openModel()
        _ = model.headroom.hub
        for _ in 0 ..< 50 where !(model.hubState is HubStateFailed) { try await Task.sleep(for: .milliseconds(100)) }
        #expect((model.hubState as? HubStateFailed)?.reason == .linkexpired)
    }

    @Test func aNormalLaunchUsesTheUsersOwnThings() {
        let normal = LaunchMode.normal.surroundings
        #expect(normal.defaults === UserDefaults.standard)
        #expect(normal.itemName == "Headroom")
        #expect(normal.pasteboard == .general)
        #expect(normal.runsServices)
        #expect(normal.opensPages)
        #expect(!normal.staysInBackground)
        #expect(normal.opensAtLaunch == nil)
    }

    // MARK: Isolation

    @Test func preferencesStayInTheTemporaryFolder() throws {
        let first = LaunchMode.critique(hubMoment: nil).surroundings
        #expect(first.defaults !== UserDefaults.standard)
        #expect(first.itemName == nil)
        let key = "critique-test-\(UUID().uuidString)"
        first.defaults.set("ring", forKey: key)
        #expect(first.defaults.string(forKey: key) == "ring")
        #expect(UserDefaults.standard.object(forKey: key) == nil)
        // Every launch starts from the same state.
        #expect(LaunchMode.critique(hubMoment: nil).surroundings.defaults.object(forKey: key) == nil)
    }

    @Test func theMacsOwnNameStaysOut() {
        #expect(LaunchMode.critique(hubMoment: nil).surroundings.macName == "Studio")
        #expect(LaunchMode.normal.surroundings.macName == Host.current().localizedName)
    }

    @Test func dataGoesToANewTemporaryFolder() throws {
        let one = try Critique.newFolder()
        let two = try Critique.newFolder()
        #expect(one != two)
        for folder in [one, two] {
            #expect(folder.path().hasPrefix(FileManager.default.temporaryDirectory.path()))
            #expect(try FileManager.default.contentsOfDirectory(atPath: folder.path()).isEmpty)
        }
    }

    @Test func theDemoAccountsCanBeUsed() async throws {
        let model = LaunchMode.critique(hubMoment: nil).surroundings.openModel()
        for _ in 0 ..< 50 where model.overview == nil { try await Task.sleep(for: .milliseconds(100)) }
        #expect(!model.isDemo)
        #expect(model.accounts.map(\.id) == ["demo-claude", "demo-codex", "demo-grok", "demo-copilot"])
        #expect(model.account(id: "demo-codex")?.resets?.availableNow == 2)
    }

    @Test func nothingReachesTheSystem() async {
        let critique = LaunchMode.critique(hubMoment: nil).surroundings
        #expect(!critique.runsServices)
        #expect(!critique.opensPages)
        #expect(critique.pasteboard != .general)

        // The controls still do what they say.
        let loginItem = critique.loginItem()
        #expect(loginItem.status == .off)
        loginItem.set(true)
        #expect(loginItem.status == .on)
        #expect(LoginItem().status != .on)

        await critique.notifications.update()
        #expect(critique.notifications.canAsk)
        await critique.notifications.request()
        #expect(critique.notifications.isAllowed)
    }

    // MARK: Dismissal

    /// Everything that means the user is somewhere else now.
    private static let leavings: [(NotificationCenter, Notification.Name)] = [
        (NSWorkspace.shared.notificationCenter, NSWorkspace.activeSpaceDidChangeNotification),
        (NSWorkspace.shared.notificationCenter, NSWorkspace.didActivateApplicationNotification),
        (.default, NSWindow.didResignKeyNotification),
        (.default, NSApplication.didChangeScreenParametersNotification),
    ]

    private func opened(_ mode: LaunchMode) throws -> (panel: PanelController, dismissals: () -> Int) {
        let model = Fixtures.model(Fixtures.typical())
        let panel = PanelController(state: PanelState(model: model), model: model, surroundings: mode.surroundings)
        var count = 0
        panel.onDismiss = { count += 1 }
        let screen = try #require(NSScreen.main)
        panel.open(under: CGRect(x: screen.frame.midX, y: screen.frame.maxY - 24, width: 24, height: 24), on: screen, itemWindow: nil)
        return (panel, { count })
    }

    @Test(arguments: 0 ..< 4)
    func onlyANormalPanelClosesWhenTheUserLeaves(_ index: Int) async throws {
        let (center, name) = Self.leavings[index]
        for (mode, expected) in [(LaunchMode.critique(hubMoment: nil), false), (.normal, true)] {
            let (panel, dismissals) = try opened(mode)
            defer { panel.close(animated: false) }
            let before = dismissals()
            center.post(name: name, object: name == NSWindow.didResignKeyNotification ? panel.window : nil)
            try await Task.sleep(for: .milliseconds(50))
            #expect((dismissals() > before) == expected, "\(mode), \(name.rawValue)")
        }
    }

    @Test func escapeAndCommandWStillCloseIt() throws {
        for key in [PanelKey.back, .close] {
            let (panel, dismissals) = try opened(.critique(hubMoment: nil))
            defer { panel.close(animated: false) }
            #expect(panel.window.onKey(key))
            #expect(dismissals() == 1)
        }
    }

    @Test func copyTakesTheSelectedAccount() throws {
        let surroundings = LaunchMode.critique(hubMoment: nil).surroundings
        let model = Fixtures.model(Fixtures.typical())
        let state = PanelState(model: model)
        let panel = PanelController(state: state, model: model, surroundings: surroundings)
        // Nothing is selected yet.
        #expect(!panel.window.onKey(.copy))
        state.toggle(model.accounts[0].id)
        #expect(panel.window.onKey(.copy))
        let text = try #require(surroundings.pasteboard.string(forType: .string))
        #expect(text.hasPrefix("\(model.accounts[0].title): "))
    }

    @Test func itHearsWhenTheLastWindowCloses() async throws {
        let surroundings = LaunchMode.critique(hubMoment: nil).surroundings
        let windows = WindowCoordinator(model: Fixtures.model(Fixtures.typical()), updates: nil, surroundings: surroundings)
        var count = 0
        windows.onLastClose = { count += 1 }
        let others = NSApp.windows
        windows.showLicences()
        let window = try #require(NSApp.windows.first { window in window.isVisible && !others.contains { $0 === window } })
        #expect(count == 0)
        window.close()
        try await Task.sleep(for: .milliseconds(100))
        #expect(count == 1)
    }

    /// A film of it covers only the place that the window had when the film began.
    @Test func itsWindowKeepsRoomForTheCardToGrow() async throws {
        let (panel, _) = try opened(.critique(hubMoment: nil))
        defer { panel.close(animated: false) }
        let atFirst = panel.window.frame
        try await Task.sleep(for: .milliseconds(900))
        #expect(panel.window.frame == atFirst)
    }

    @Test func itLeavesTheKeyboardToTheUser() throws {
        let (panel, _) = try opened(.critique(hubMoment: nil))
        defer { panel.close(animated: false) }
        #expect(panel.isOpen)
        #expect(!panel.window.isKeyWindow)
    }
}
