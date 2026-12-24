import Foundation

/// The rules for confirming something that cannot be undone. With the pointer you hold until the
/// button is full. With the keyboard or VoiceOver you activate it twice, and not as a double tap.
/// Either way it confirms once, and never again.
///
/// Times are seconds on any clock that only goes forward, also while the Mac sleeps.
struct HoldGesture: Equatable {
    enum Phase: Equatable {
        case idle
        case holding(since: TimeInterval)
        /// Let go too early: the button says what to do.
        case hinting(until: TimeInterval)
        /// Activated once from the keyboard or by VoiceOver: the next time confirms.
        case armed(since: TimeInterval, until: TimeInterval)
        case confirmed
    }

    var duration = Motion.holdToUse
    var hintFor = 1.8
    var armedFor = 4.0
    /// VoiceOver first says what the button wants now, and the user has to find it again.
    var armedForVoiceOver = 30.0
    /// Two presses closer together than this are one slip of the finger.
    var shortestGap = 0.5
    private(set) var phase = Phase.idle

    init() {}

    mutating func press(at time: TimeInterval) {
        guard phase != .confirmed else { return }
        if case .holding = phase { return }
        phase = .holding(since: time)
    }

    /// Whether letting go confirmed: only when the hold was already long enough.
    mutating func release(at time: TimeInterval) -> Bool {
        guard case .holding = phase else { return false }
        if tick(at: time) { return true }
        phase = .hinting(until: time + hintFor)
        return false
    }

    /// The pointer left the button, which takes the press back.
    mutating func cancel() {
        if case .holding = phase { phase = .idle }
    }

    /// Return or Space, or VoiceOver when it is `spoken`. Whether it confirmed.
    mutating func activate(at time: TimeInterval, spoken: Bool = false) -> Bool {
        switch phase {
        case .confirmed, .holding:
            return false
        case let .armed(since, _) where time < since + shortestGap:
            return false
        case let .armed(_, until) where time < until:
            phase = .confirmed
            return true
        default:
            phase = .armed(since: time, until: time + (spoken ? armedForVoiceOver : armedFor))
            return false
        }
    }

    /// Time passed. Whether the hold just confirmed, which it says once.
    mutating func tick(at time: TimeInterval) -> Bool {
        guard let deadline, time >= deadline else { return false }
        if case .holding = phase {
            phase = .confirmed
            return true
        }
        phase = .idle
        return false
    }

    /// Takes back a first press, as when the user goes elsewhere.
    mutating func disarm() {
        if phase != .confirmed { phase = .idle }
    }

    /// When the phase ends by itself, if it does.
    var deadline: TimeInterval? {
        switch phase {
        case let .holding(since): since + duration
        case let .hinting(until): until
        case let .armed(_, until): until
        case .idle, .confirmed: nil
        }
    }

    var isHolding: Bool {
        if case .holding = phase { true } else { false }
    }
}
