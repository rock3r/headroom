import Testing
@testable import HeadroomApp

/// The gesture behind a reference, as `#expect` cannot call what changes a value.
private final class Hold {
    private var gesture = HoldGesture()
    var phase: HoldGesture.Phase { gesture.phase }
    var hintFor: Double { gesture.hintFor }

    func press(at time: Double) { gesture.press(at: time) }
    func cancel() { gesture.cancel() }
    func disarm() { gesture.disarm() }
    func tick(at time: Double) -> Bool { gesture.tick(at: time) }
    func release(at time: Double) -> Bool { gesture.release(at: time) }
    func activate(at time: Double, spoken: Bool = false) -> Bool { gesture.activate(at: time, spoken: spoken) }
}

/// Using a reset spends something real, so the button must act once, and never by accident.
struct HoldGestureTests {
    @Test func aFullHoldConfirmsOnce() {
        let hold = Hold()
        hold.press(at: 0)
        #expect(!hold.tick(at: 1.1))
        #expect(hold.tick(at: 1.2))
        #expect(!hold.tick(at: 2))
        #expect(!hold.release(at: 2))
        hold.press(at: 3)
        #expect(!hold.tick(at: 9))
        #expect(!hold.activate(at: 10))
    }

    @Test func lettingGoEarlyOnlyHints() {
        let hold = Hold()
        hold.press(at: 0)
        #expect(!hold.release(at: 1))
        #expect(hold.phase == .hinting(until: 1 + hold.hintFor))
        #expect(!hold.tick(at: 5))
        #expect(hold.phase == .idle)
    }

    @Test func aLateTimerDoesNotLoseTheHold() {
        let hold = Hold()
        hold.press(at: 0)
        #expect(hold.release(at: 1.5))
    }

    @Test func leavingTheButtonTakesThePressBack() {
        let hold = Hold()
        hold.press(at: 0)
        hold.cancel()
        #expect(!hold.tick(at: 5))
        #expect(!hold.release(at: 5))
    }

    @Test func theKeyboardPressesTwice() {
        let hold = Hold()
        #expect(!hold.activate(at: 0))
        #expect(hold.activate(at: 2))
        #expect(!hold.activate(at: 2.1))
    }

    @Test func theFirstPressIsForgotten() {
        let hold = Hold()
        #expect(!hold.activate(at: 0))
        #expect(!hold.activate(at: 4.5))
    }

    /// VoiceOver first has to say what the button wants now.
    @Test func voiceOverHasMoreTimeForTheSecondPress() {
        let hold = Hold()
        #expect(!hold.activate(at: 0, spoken: true))
        #expect(!hold.tick(at: 20))
        #expect(hold.activate(at: 25, spoken: true))
    }

    @Test func voiceOversFirstPressIsForgottenToo() {
        let hold = Hold()
        #expect(!hold.activate(at: 0, spoken: true))
        #expect(!hold.activate(at: 31, spoken: true))
    }

    @Test func aDoubleTapIsOnePress() {
        let hold = Hold()
        #expect(!hold.activate(at: 0))
        #expect(!hold.activate(at: 0.1))
        #expect(!hold.activate(at: 0.4))
        #expect(hold.activate(at: 1))
    }

    @Test func goingElsewhereTakesTheFirstPressBack() {
        let hold = Hold()
        #expect(!hold.activate(at: 0))
        hold.disarm()
        #expect(!hold.activate(at: 1))
    }

    @Test func aHoldDoesNotStartOver() {
        let hold = Hold()
        hold.press(at: 0)
        hold.press(at: 1)
        #expect(hold.tick(at: 1.2))
    }
}
