import SwiftUI
import Testing
@testable import HeadroomApp

struct AccountLayoutTests {
    @Test func `the badge and number start on opposite sides of the zoom crop`() {
        let layout = AccountLayout(size: CGSize(width: 300, height: 150), frames: [
            .badge: CGRect(x: 15, y: 15, width: 45, height: 45),
            .percent: CGRect(x: 210, y: 15, width: 60, height: 30),
        ])
        let screen = CGSize(width: 400, height: 880)

        #expect(layout.frame(for: .badge, in: screen) == CGRect(x: 20, y: 20, width: 60, height: 60))
        #expect(layout.frame(for: .percent, in: screen) == CGRect(x: 280, y: 20, width: 80, height: 40))
    }

    @Test func `meters match by window even when detail reverses their order`() {
        let layout = AccountLayout(size: CGSize(width: 320, height: 180), frames: [
            .meter("weekly"): CGRect(x: 80, y: 84, width: 150, height: 12),
            .meter("session"): CGRect(x: 20, y: 108, width: 280, height: 12),
        ])
        let landscape = CGSize(width: 800, height: 360)

        #expect(layout.frame(for: .meter("session"), in: landscape) == CGRect(x: 120, y: 216, width: 560, height: 24))
        #expect(layout.frame(for: .meter("weekly"), in: landscape) == CGRect(x: 240, y: 168, width: 300, height: 24))
        #expect(layout.frame(for: .meter("opus"), in: landscape) == nil)
    }
}
