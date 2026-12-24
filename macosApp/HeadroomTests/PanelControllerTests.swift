import AppKit
@testable import HeadroomApp
import SwiftUI
import Testing

@Suite("The panel's window", .serialized)
@MainActor
struct PanelControllerTests {
    @Test("It draws its card every time it opens", arguments: [600, 40])
    func drawsAgain(closedFor pause: Int) async throws {
        let model = Fixtures.model(Fixtures.typical())
        let state = PanelState(model: model)
        let panel = PanelController(state: state, model: model)
        let screen = try #require(NSScreen.main)
        let anchor = CGRect(x: screen.frame.midX, y: screen.frame.maxY - 24, width: 24, height: 24)
        for opening in 1 ... 6 {
            panel.open(under: anchor, on: screen, itemWindow: nil, animated: opening != 4)
            try await Task.sleep(for: .milliseconds(600))
            #expect(panel.isOpen)
            #expect(drawnPixels(panel) > 1000, "Opening \(opening) is blank")
            panel.close()
            #expect(!panel.isOpen)
            // Shorter than the closing takes, or longer.
            try await Task.sleep(for: .milliseconds(pause))
        }
        panel.close(animated: false)
    }

    @Test("At rest it is as tall as its card, and it makes room before the card grows")
    func fitsItsCard() async throws {
        let model = Fixtures.model(Fixtures.typical())
        let state = PanelState(model: model)
        let panel = PanelController(state: state, model: model)
        let screen = try #require(NSScreen.main)
        panel.open(under: CGRect(x: screen.frame.midX, y: screen.frame.maxY - 24, width: 24, height: 24), on: screen, itemWindow: nil, byItself: true)
        defer { panel.close(animated: false) }
        let top = panel.window.frame.maxY
        try await settled(panel, state)
        let folded = state.cardHeight

        state.toggle(model.accounts[0].id)
        for _ in 0 ..< 30 {
            try await Task.sleep(for: .milliseconds(10))
            #expect(panel.window.frame.height >= state.cardHeight)
            #expect(panel.window.frame.maxY == top)
        }
        try await settled(panel, state)
        #expect(state.cardHeight > folded)

        state.toggle(model.accounts[0].id)
        try await Task.sleep(for: .milliseconds(400))
        try await settled(panel, state)
        #expect(abs(state.cardHeight - folded) < 1)
        #expect(panel.window.frame.maxY == top)
    }

    private func settled(_ panel: PanelController, _ state: PanelState) async throws {
        for _ in 0 ..< 60 where abs(panel.window.frame.height - state.cardHeight - PanelController.bleed) > 1 {
            try await Task.sleep(for: .milliseconds(50))
        }
        #expect(state.cardHeight > 100)
        #expect(abs(panel.window.frame.height - state.cardHeight - PanelController.bleed) <= 1)
    }

    private func drawnPixels(_ panel: PanelController) -> Int {
        guard let view = panel.window.contentView, let bitmap = view.bitmapImageRepForCachingDisplay(in: view.bounds) else { return 0 }
        view.cacheDisplay(in: view.bounds, to: bitmap)
        var count = 0
        for y in stride(from: 0, to: bitmap.pixelsHigh, by: 4) {
            for x in stride(from: 0, to: bitmap.pixelsWide, by: 4) where (bitmap.colorAt(x: x, y: y)?.alphaComponent ?? 0) > 0.3 { count += 1 }
        }
        return count
    }
}
