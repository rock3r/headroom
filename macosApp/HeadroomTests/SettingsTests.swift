import AppKit
@testable import HeadroomApp
import SwiftUI
import Testing

@Suite("The Settings window")
@MainActor
struct SettingsWindowTests {
    /// The content hangs from the toolbar, and the window is as tall as the tab it shows.
    @Test("Every tab fits the window and starts under the toolbar")
    func fitsItsTab() async throws {
        let controller = SettingsController(
            model: Fixtures.model(Fixtures.typical()), updates: nil, surroundings: Surroundings(), addAccount: {}, signIn: { _ in }
        )
        let window = try #require(controller.window)
        var heights: [SettingsTab: Double] = [:]
        for tab in SettingsTab.allCases {
            controller.select(tab)
            window.layoutIfNeeded()
            try await Task.sleep(for: .milliseconds(300))
            let host = try #require(page(in: window))
            let top = host.convert(host.bounds, to: nil).maxY
            #expect(abs(top - window.contentLayoutRect.maxY) <= 1, "\(tab)")
            heights[tab] = window.contentLayoutRect.height
        }
        #expect(heights.values.allSatisfy { $0 > 150 && $0 < 700 }, "\(heights)")
        #expect(Set(heights.values).count > 1, "Each tab has a height of its own")
    }

    /// macOS gives the focus to the first control. On a page that opens with a list, that was its arrow,
    /// and the ring around it looked like a fault.
    @Test("Nothing has the focus when the window opens", arguments: SettingsTab.allCases)
    func opensWithoutFocus(tab: SettingsTab) async throws {
        let controller = SettingsController(
            model: Fixtures.model(Fixtures.typical()), updates: nil, surroundings: Surroundings(), addAccount: {}, signIn: { _ in }
        )
        let window = try #require(controller.window)
        window.setFrameOrigin(CGPoint(x: -4000, y: 0))
        controller.select(tab)
        window.orderFrontRegardless()
        window.makeKeyAndOrderFront(nil)
        // The tests run in the background, where macOS makes no window the key one.
        window.becomeKey()
        defer { window.close() }
        try await Task.sleep(for: .milliseconds(300))
        #expect(window.firstResponder === window)
    }

    /// The view that shows the selected tab.
    private func page(in window: NSWindow) -> NSView? {
        func find(_ view: NSView) -> NSView? {
            if String(describing: type(of: view)).hasPrefix("NSHostingView") { return view }
            return view.subviews.lazy.compactMap(find).first
        }
        return window.contentView.flatMap(find)
    }
}

@Suite("Colours to read")
@MainActor
struct InkTests {
    @Test("An accent colour turns into one that can be read", arguments: [ColorScheme.light, .dark], [NSColor.systemYellow, .systemBlue, .systemPink, .systemGray, .systemGreen])
    func accents(scheme: ColorScheme, accent: NSColor) {
        let surface = Ink.surface(scheme)
        #expect(Ink.contrast(Ink.readable(accent, on: surface, ratio: 4.8), surface) >= 4.8)
    }

    @Test("The red of a limit in trouble can be read", arguments: [ColorScheme.light, .dark])
    func alarm(scheme: ColorScheme) {
        #expect(Ink.contrast(NSColor(Ink.alarm(scheme)), Ink.surface(scheme)) >= 4.5)
    }
}
