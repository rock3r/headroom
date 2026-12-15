import Testing
@testable import HeadroomApp

struct HeroRingTests {
    @Test func `the track fills the space the quota leaves`() {
        #expect(HeroRing.track(fraction: 0, gap: 0) == 0 ... 1)
        #expect(HeroRing.track(fraction: 0.5, gap: 0.02) == 0.52 ... 0.98)
    }

    @Test(arguments: [0.96, 0.97, 1.0])
    func `a nearly full ring draws no track`(fraction: Double) {
        // A zero-length trim with round caps still draws a dot near 12 o'clock.
        #expect(HeroRing.track(fraction: fraction, gap: 0.02) == nil)
    }
}
