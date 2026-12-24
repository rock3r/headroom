import SwiftUI

/// Turns while the numbers are on their way, then slows down and comes to rest upright.
struct RefreshButton: View {
    let isRefreshing: Bool
    let action: () -> Void
    @State private var spin: RefreshSpin?
    @Environment(\.calm) private var calm

    var body: some View {
        Button(action: action) {
            Label {
                Text("Refresh")
            } icon: {
                // Drawn from the clock, so there is no seam between one turn and the next.
                TimelineView(.animation(paused: spin == nil)) { context in
                    RefreshIcon(turns: spin?.turns(at: context.date) ?? 0)
                }
            }
        }
        // The turning says that it is at work. Fading as well would look like two changes.
        .buttonStyle(IconButtonStyle(isBusy: isRefreshing && !calm))
        .disabled(isRefreshing)
        .help("Refresh (⌘R)")
        .onChange(of: isRefreshing, initial: true) {
            guard !calm else { return spin = nil }
            if isRefreshing {
                spin = spin?.restarted(at: .now) ?? RefreshSpin(start: .now)
            } else {
                spin?.stop(at: .now)
            }
        }
        .task(id: spin?.end) {
            guard let end = spin?.end else { return }
            try? await Task.sleep(for: .seconds(max(end.timeIntervalSinceNow, 0) + 0.05))
            if !Task.isCancelled { spin = nil }
        }
    }
}

struct RefreshIcon: View {
    let turns: Double

    var body: some View {
        Image(systemName: "arrow.clockwise")
            .rotationEffect(.degrees(turns.truncatingRemainder(dividingBy: 1) * 360), anchor: Self.centre)
    }

    /// The middle of the symbol's circle, measured. The arrowhead sticks out at the top, so the
    /// circle is lower than the middle of the frame, and would wobble if it turned around that.
    private static let centre = UnitPoint(x: 0.498, y: 0.575)
}

/// How far the refresh icon has turned at any moment: it gets up to speed, keeps it, and brakes into
/// the end of a turn.
struct RefreshSpin: Equatable {
    private(set) var start: Date
    private(set) var end: Date?
    /// Where it started, when it was still turning from the refresh before.
    private var from = 0.0
    private var target = Double.infinity

    /// Turns a second.
    static let speed = 1.25
    private static let rampUp = 0.2
    private static let brake = 0.5

    init(start: Date) { self.start = start }

    func turns(at date: Date) -> Double {
        if let end {
            let left = end.timeIntervalSince(date)
            if left <= 0 { return target }
            if left < Self.brake { return target - Self.speed * left * left / (2 * Self.brake) }
        }
        return cruise(date.timeIntervalSince(start))
    }

    /// The refresh is over: it goes on to the end of the first turn that leaves it room to brake.
    mutating func stop(at date: Date) {
        guard end == nil else { return }
        let braking = Self.speed * Self.brake / 2
        // It is up to speed before it brakes, also after a refresh that took no time.
        let soonest = max(date.timeIntervalSince(start), Self.rampUp)
        target = max((cruise(soonest) + braking).rounded(.up), 1)
        let cruising = (target - braking - from) / Self.speed + Self.rampUp / 2
        end = start + cruising + Self.brake
    }

    /// Another refresh, from wherever it is now.
    func restarted(at date: Date) -> RefreshSpin {
        guard end != nil else { return self }
        var next = RefreshSpin(start: date)
        next.from = turns(at: date).truncatingRemainder(dividingBy: 1)
        return next
    }

    private func cruise(_ time: Double) -> Double {
        let time = max(time, 0)
        return from + Self.speed * (time < Self.rampUp ? time * time / (2 * Self.rampUp) : time - Self.rampUp / 2)
    }
}
