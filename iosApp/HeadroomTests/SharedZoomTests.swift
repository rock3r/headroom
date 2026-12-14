import SwiftUI
import Testing
import UIKit
@testable import HeadroomApp

@MainActor struct SharedZoomTests {
    @Test func `changing Reduce Motion keeps an open screen's state`() async throws {
        let appearances = Counter()
        let host = UIHostingController(rootView: ZoomedScreen(reduced: false, appearances: appearances))
        let window = UIWindow(frame: CGRect(x: 0, y: 0, width: 400, height: 800))
        window.rootViewController = host
        window.makeKeyAndVisible()
        defer { window.isHidden = true }
        try await Task.sleep(for: .milliseconds(100))
        #expect(appearances.count == 1)

        host.rootView = ZoomedScreen(reduced: true, appearances: appearances)
        host.view.layoutIfNeeded()
        try await Task.sleep(for: .milliseconds(100))
        #expect(appearances.count == 1)
    }
}

@MainActor private final class Counter {
    var count = 0
}

private struct ZoomedScreen: View {
    let reduced: Bool
    let appearances: Counter
    @Namespace private var namespace

    var body: some View {
        Color.clear
            .onAppear { appearances.count += 1 }
            .modifier(SharedZoom(source: 0, namespace: namespace))
            .environment(\.headroomReduceMotion, reduced)
    }
}
