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

/// Finds places on the rail for its markers and its labels, and stops for the keyboard.
enum RailLayout {
    /// Where markers of this `width` go for moments at `xs`, which must rise. Markers that would
    /// cover each other move aside, each group as little as it can, and all of them stay in `range`.
    static func spread(_ xs: [Double], width: Double, in range: ClosedRange<Double>) -> [Double] {
        guard xs.count > 1 else { return xs.map { min(max($0, range.lowerBound), range.upperBound) } }
        // More markers than fit overlap evenly.
        let step = min(width, (range.upperBound - range.lowerBound) / Double(xs.count - 1))
        struct Group {
            var first: Double
            var count: Int
        }
        /// The place of a group's first marker, for the least movement of all of them.
        func place(_ first: Double, _ count: Int) -> Double {
            min(max(first, range.lowerBound), range.upperBound - Double(count - 1) * step)
        }
        var groups: [Group] = []
        for x in xs {
            groups.append(Group(first: place(x, 1), count: 1))
            while groups.count > 1, let last = groups.last {
                let previous = groups[groups.count - 2]
                guard previous.first + Double(previous.count) * step > last.first + 1e-9 else { break }
                let count = previous.count + last.count
                let wish = (previous.first * Double(previous.count) + (last.first - Double(previous.count) * step) * Double(last.count)) / Double(count)
                groups.removeLast(2)
                groups.append(Group(first: place(wish, count), count: count))
            }
        }
        return groups.flatMap { group in (0 ..< group.count).map { group.first + Double($0) * step } }
    }

    /// The middle of the label for the moment at `x`: under it, but clear of the "Now" at the start,
    /// which ends at `start`, and on the rail.
    static func label(at x: Double, width: Double, after start: Double, end: Double) -> Double {
        max(min(x, end - width / 2), start + labelGap + width / 2)
    }

    /// The least room between two labels.
    static let labelGap = 6.0

    static func touches(_ one: ClosedRange<Double>, _ other: ClosedRange<Double>) -> Bool {
        one.lowerBound - labelGap < other.upperBound && other.lowerBound - labelGap < one.upperBound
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

    /// The next stop for Option and an arrow key: the reset after or before `date`, or nil to go back
    /// to now.
    static func step(from date: Date?, now: Date, moments: [Date], forward: Bool) -> Date? {
        let here = date ?? now
        return forward
            ? moments.first { $0 > here } ?? date
            : moments.last { $0 < here && $0 > now }
    }

    /// The next stop for an arrow key: the whole hour after or before `date`, or nil to go back to
    /// now.
    static func hour(from date: Date?, now: Date, end: Date, forward: Bool, calendar: Calendar = .current) -> Date? {
        guard let hour = calendar.dateInterval(of: .hour, for: date ?? now) else { return date }
        if forward { return hour.end <= end ? hour.end : date }
        guard let date else { return nil }
        let before = hour.start < date ? hour.start : calendar.dateInterval(of: .hour, for: date.addingTimeInterval(-1))?.start
        return before.flatMap { $0 > now ? $0 : nil }
    }
}
