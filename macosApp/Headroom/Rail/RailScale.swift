import Foundation

/// Where a moment sits on the time rail. The next hours get more room than the last days, as things
/// close by look bigger.
struct RailScale: Equatable {
    let start: Date
    let span: TimeInterval
    static let exponent = 0.55

    init(start: Date, end: Date) {
        self.start = start
        span = max(end.timeIntervalSince(start), 1)
    }

    /// From 0, now, to 1, the end of the rail. Moments outside it stay at its ends.
    func fraction(of date: Date) -> Double {
        let part = min(max(date.timeIntervalSince(start) / span, 0), 1)
        return pow(part, Self.exponent)
    }

    func date(at fraction: Double) -> Date {
        let part = pow(min(max(fraction, 0), 1), 1 / Self.exponent)
        return start.addingTimeInterval(part * span)
    }

    /// The start of each day on the rail, today's excepted.
    func days(calendar: Calendar = .current) -> [Date] {
        var days: [Date] = []
        var day = calendar.startOfDay(for: start)
        while let next = calendar.date(byAdding: .day, value: 1, to: day), next < start.addingTimeInterval(span) {
            // Where the clocks change at midnight, a day can start at 1:00. The next one does not.
            day = calendar.startOfDay(for: next)
            days.append(day)
        }
        return days
    }
}

/// Puts the beads of the rail in lanes, so that two resets close together do not cover each other.
enum RailLayout {
    struct Spot: Equatable {
        let x: Double
        /// 0 is on the rail, and each next lane is above the last.
        let lane: Int
    }

    /// `xs` must rise. A bead goes in the lowest lane with room for it. When no lane has room it
    /// goes in the one with the most, and the beads overlap a little.
    static func spots(xs: [Double], width: Double, lanes: Int) -> [Spot] {
        var ends = [Double](repeating: -.infinity, count: max(lanes, 1))
        return xs.map { x in
            let free = ends.firstIndex { $0 + width <= x }
            let lane = free ?? ends.indices.min { ends[$0] < ends[$1] } ?? 0
            ends[lane] = x
            return Spot(x: x, lane: lane)
        }
    }

    /// The reset at `xs` that holds a pointer at `place`, if any. It holds the pointer after it more
    /// than before it, so the hours up to a reset, when a limit is fullest, stay within reach.
    static func magnet(_ place: Double, xs: [Double], before: Double, after: Double) -> Int? {
        xs.indices.filter { (-before ... after).contains(place - xs[$0]) }.min { abs(xs[$0] - place) < abs(xs[$1] - place) }
    }

    /// The resets passed when the rail moves from `old` to `new`.
    static func crossed(_ moments: [Date], from old: Date, to new: Date) -> Int {
        let (low, high) = old < new ? (old, new) : (new, old)
        return moments.count { $0 > low && $0 <= high }
    }

    /// The next stop for an arrow key: the reset after or before `date`, or nil to go back to now.
    static func step(from date: Date?, now: Date, moments: [Date], forward: Bool) -> Date? {
        let here = date ?? now
        return forward
            ? moments.first { $0 > here } ?? date
            : moments.last { $0 < here && $0 > now }
    }
}
