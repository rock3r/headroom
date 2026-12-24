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
