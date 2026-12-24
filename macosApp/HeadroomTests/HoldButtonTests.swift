import AppKit
import SwiftUI
import Testing
@testable import HeadroomApp

/// Presses the button with mouse events in a real window, as its gesture depends on how SwiftUI
/// delivers them.
@MainActor
@Suite(.serialized)
struct HoldButtonTests {
    @MainActor
    private final class Stage {
        var confirmed = 0
        let window: NSWindow
        private static let size = CGSize(width: 220, height: 60)

        init(scrolls: Bool = false) {
            window = NSWindow(contentRect: CGRect(origin: CGPoint(x: -3000, y: 0), size: Self.size), styleMask: .borderless, backing: .buffered, defer: false)
            window.isReleasedWhenClosed = false
            let button = HoldToConfirmButton(title: "Hold", armedTitle: "Again", tint: .green) { [weak self] in self?.confirmed += 1 }
                .padding(15)
            window.contentView = NSHostingView(rootView: Group {
                if scrolls { ScrollView { button } } else { button }
            }.frame(width: Self.size.width, height: Self.size.height))
            window.orderFrontRegardless()
        }

        func send(_ type: NSEvent.EventType, x: Double = 110) {
            guard let event = NSEvent.mouseEvent(
                with: type, location: CGPoint(x: x, y: 30), modifierFlags: [], timestamp: ProcessInfo.processInfo.systemUptime,
                windowNumber: window.windowNumber, context: nil, eventNumber: 0, clickCount: 1, pressure: type == .leftMouseUp ? 0 : 1
            ) else { return }
            window.sendEvent(event)
        }

        func wait(_ seconds: Double) async { try? await Task.sleep(for: .seconds(seconds)) }
    }

    @Test(arguments: [false, true]) func aFullHoldConfirmsOnce(scrolls: Bool) async {
        let stage = Stage(scrolls: scrolls)
        await stage.wait(0.2)
        stage.send(.leftMouseDown)
        await stage.wait(0.6)
        #expect(stage.confirmed == 0)
        await stage.wait(1.2)
        #expect(stage.confirmed == 1)
        stage.send(.leftMouseUp)
        await stage.wait(0.2)
        #expect(stage.confirmed == 1)
        stage.window.close()
    }

    @Test func aShortHoldDoesNot() async {
        let stage = Stage()
        await stage.wait(0.2)
        stage.send(.leftMouseDown)
        await stage.wait(0.5)
        stage.send(.leftMouseUp)
        await stage.wait(1.5)
        #expect(stage.confirmed == 0)
        stage.window.close()
    }

    @Test func draggingOffTheButtonDoesNot() async {
        let stage = Stage()
        await stage.wait(0.2)
        stage.send(.leftMouseDown)
        await stage.wait(0.3)
        stage.send(.leftMouseDragged, x: 400)
        await stage.wait(1.5)
        #expect(stage.confirmed == 0)
        stage.send(.leftMouseUp, x: 400)
        stage.window.close()
    }
}
