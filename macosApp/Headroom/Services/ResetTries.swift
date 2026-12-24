import Foundation
import HeadroomKit
import UserNotifications

/// Decides when a reset that Headroom could not use yet is worth a word. A try that fails is
/// repeated every minute, and most work the second time.
struct ResetTries {
    static let enough = 3
    /// So close to its end there may be no other try: HeadroomKit makes none in the last two
    /// minutes, as a late one could use the next reset instead.
    static let lastMinutes: TimeInterval = 3.5 * 60

    private struct Failing {
        var result: AutoResetUi
        var count: Int
        var isSaid: Bool

        func timeLeft(_ now: Date) -> TimeInterval {
            Date(epochSeconds: result.expiresAtEpochSeconds).timeIntervalSince(now)
        }
    }

    private var failing: [String: Failing] = [:]

    /// What to say after a try.
    mutating func notice(for result: AutoResetUi, now: Date = .now) -> UNNotificationRequest? {
        guard result.isTriedAgain else {
            failing[result.key] = nil
            return ResetNotices.outcome(result)
        }
        var reset = failing[result.key] ?? Failing(result: result, count: 0, isSaid: false)
        // Waiting is not a try.
        if result.outcome != "waiting" { reset.count += 1 }
        reset.result = result
        let isLast = reset.timeLeft(now) < Self.lastMinutes
        let isDue = reset.count >= Self.enough || isLast || result.outcome == "signInAgain"
        defer { failing[result.key] = reset }
        guard isDue, !reset.isSaid else { return nil }
        reset.isSaid = true
        return ResetNotices.outcome(result)
    }

    /// Forgets the resets that a run had nothing to say about: they are gone, by the user's own hand
    /// for example. In the last minutes a run says nothing about any.
    mutating func keep(_ keys: Set<String>, now: Date = .now) {
        failing = failing.filter { keys.contains($0.key) || $0.value.timeLeft(now) < Self.lastMinutes }
    }

    /// The resets that expired while the tries still failed.
    mutating func lost(now: Date = .now) -> [AutoResetUi] {
        let over = failing.values.filter { $0.timeLeft(now) <= 0 }.map(\.result)
        for result in over { failing[result.key] = nil }
        return over
    }
}
