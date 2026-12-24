import Foundation

/// When to ask the providers for new numbers.
enum SyncPolicy {
    /// Numbers older than this are asked for again when the user looks.
    static let freshFor: TimeInterval = 2 * 60
    /// Providers need a moment after a reset before they report it.
    static let resetDelay: TimeInterval = 15
    /// The network is not back at once when the Mac wakes.
    static let wakeDelay = Duration.seconds(5)
    static let networkDelay = Duration.seconds(2)

    static func shouldRefreshOnOpen(updatedAt: Date?, now: Date) -> Bool {
        guard let updatedAt else { return true }
        return now.timeIntervalSince(updatedAt) > freshFor
    }

    /// A sync that brought nothing is tried again after this, once.
    static let retryDelay: TimeInterval = 90

    /// When to sync next, or nil when only the user asks for it. `minutes` is how often the user
    /// wants it, `last` the last sync, `reset` the reset that is waited for, and `retry` when to try
    /// a failed sync again.
    static func nextSync(last: Date?, minutes: Int?, reset: Date?, retry: Date? = nil, now: Date) -> Date? {
        guard let minutes else { return nil }
        let regular = last.map { $0.addingTimeInterval(Double(minutes) * 60) } ?? now
        let afterReset = reset?.addingTimeInterval(resetDelay)
        return max([regular, afterReset, retry].compactMap(\.self).min() ?? regular, now)
    }

    /// The reset to wait for. One whose time has come stays until the sync that follows it, even
    /// though it is no longer among those `upcoming`.
    static func awaited(current: Date?, upcoming: [Date], now: Date) -> Date? {
        if let current, current <= now { return current }
        return upcoming.filter { $0 > now }.min()
    }

    /// How late the sync may be, so macOS can do it together with other work.
    static func tolerance(until date: Date, now: Date) -> TimeInterval {
        min(max(date.timeIntervalSince(now) * 0.1, 1), 60)
    }
}
