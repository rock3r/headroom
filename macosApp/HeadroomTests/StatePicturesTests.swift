import Foundation
import Testing
@testable import HeadroomApp

/// Draws every state of the panel, the menu bar item and the windows, and attaches the pictures to
/// the test report for a person to look at. A state that cannot be drawn fails.
@MainActor
@Suite(.serialized)
struct StatePicturesTests {
    @Test(arguments: [false, true])
    func panel(dark: Bool) async throws {
        for scene in Fixtures.scenes {
            attach(try #require(await StateRenderer.png(scene, dark: dark), "\(scene.name)"), "panel-\(scene.name)", dark)
        }
    }

    @Test(arguments: [false, true])
    func windows(dark: Bool) async throws {
        for scene in await WindowScenes.all() {
            let data = await StateRenderer.png(size: scene.size, dark: dark) { scene.view }
            attach(try #require(data, "\(scene.name)"), scene.name, dark)
        }
    }

    @Test func menuBarItem() async throws {
        let data = await StateRenderer.png(size: CGSize(width: 1180, height: 260), dark: false) { StatusSheet() }
        attach(try #require(data), "menu-bar-item", false)
    }

    private func attach(_ png: Data, _ name: String, _ dark: Bool) {
        Attachment.record(png, named: "\(name)-\(dark ? "dark" : "light").png")
    }
}
