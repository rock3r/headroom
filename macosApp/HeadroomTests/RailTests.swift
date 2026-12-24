import Foundation
import Testing
@testable import HeadroomApp

struct RailTests {
    private let start = Date(timeIntervalSince1970: 1_798_108_200)
    private var scale: RailScale { RailScale(start: start, end: start.addingTimeInterval(7 * 86_400)) }

    @Test(arguments: [0, 0.1, 0.33, 0.5, 0.9, 1])
    func placeAndMomentAgree(fraction: Double) {
        #expect(abs(scale.fraction(of: scale.date(at: fraction)) - fraction) < 1e-9)
    }

    @Test func closeByGetsMoreRoom() {
        let firstDay = scale.fraction(of: start.addingTimeInterval(86_400))
        let lastDay = 1 - scale.fraction(of: start.addingTimeInterval(6 * 86_400))
        #expect(firstDay > 3 * lastDay)
    }

    @Test func staysOnTheRail() {
        #expect(scale.fraction(of: start.addingTimeInterval(-50)) == 0)
        #expect(scale.fraction(of: start.addingTimeInterval(9 * 86_400)) == 1)
        #expect(scale.date(at: -2) == start)
        #expect(scale.date(at: 3) == start.addingTimeInterval(7 * 86_400))
    }

    @Test func daysStartAtMidnightEvenWhenTheClockChanges() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = try #require(TimeZone(identifier: "Europe/Rome"))
        // The clocks go forward on Sunday 29 March 2026.
        let friday = try #require(calendar.date(from: DateComponents(year: 2026, month: 3, day: 27, hour: 15)))
        let days = RailScale(start: friday, end: friday.addingTimeInterval(7 * 86_400)).days(calendar: calendar)
        #expect(days.count == 7)
        #expect(days.allSatisfy { calendar.component(.hour, from: $0) == 0 })
    }

    @Test func beadsDoNotCoverEachOther() {
        let spots = RailLayout.spots(xs: [0, 5, 10, 40], width: 18, lanes: 3)
        #expect(spots.map(\.lane) == [0, 1, 2, 0])
    }

    @Test func aFullRailUsesTheLaneWithMostRoom() {
        let spots = RailLayout.spots(xs: [0, 4, 8, 12], width: 18, lanes: 3)
        #expect(spots.map(\.lane) == [0, 1, 2, 0])
        #expect(RailLayout.spots(xs: [], width: 18, lanes: 3).isEmpty)
    }

    @Test func resetsAttractThePointer() {
        func magnet(_ place: Double, _ xs: [Double] = [10, 50, 52]) -> Int? { RailLayout.magnet(place, xs: xs, before: 2, after: 6) }
        #expect(magnet(48.5) == 1)
        #expect(magnet(56) == 2)
        #expect(magnet(30) == nil)
        #expect(magnet(30, []) == nil)
    }

    /// Just before a reset a limit is at its fullest, which is worth a look.
    @Test func theMomentsBeforeAResetStayWithinReach() {
        #expect(RailLayout.magnet(47, xs: [50], before: 2, after: 6) == nil)
        #expect(RailLayout.magnet(55, xs: [50], before: 2, after: 6) == 0)
    }

    @Test func countsTheResetsThatTheRailPasses() {
        let moments = [10.0, 20, 30].map(start.addingTimeInterval)
        func crossed(_ from: Double, _ to: Double) -> Int {
            RailLayout.crossed(moments, from: start.addingTimeInterval(from), to: start.addingTimeInterval(to))
        }
        #expect(crossed(0, 9) == 0)
        #expect(crossed(0, 10) == 1)
        #expect(crossed(10, 15) == 0)
        #expect(crossed(5, 25) == 2)
        #expect(crossed(25, 5) == 2)
    }

    /// In Chile the clocks go forward at midnight, so that day has no 0:00.
    @Test func daysStartRightWhereMidnightIsSkipped() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = try #require(TimeZone(identifier: "America/Santiago"))
        let friday = try #require(calendar.date(from: DateComponents(year: 2026, month: 9, day: 4, hour: 15)))
        let days = RailScale(start: friday, end: friday.addingTimeInterval(5 * 86_400)).days(calendar: calendar)
        #expect(days.count == 5)
        #expect(days.allSatisfy { $0 == calendar.startOfDay(for: $0) })
        #expect(days.map { calendar.component(.hour, from: $0) } == [0, 1, 0, 0, 0])
    }

    @Test func arrowsGoFromResetToReset() {
        let moments = [10.0, 20].map(start.addingTimeInterval)
        #expect(RailLayout.step(from: nil, now: start, moments: moments, forward: true) == moments[0])
        #expect(RailLayout.step(from: moments[0], now: start, moments: moments, forward: true) == moments[1])
        #expect(RailLayout.step(from: moments[1], now: start, moments: moments, forward: true) == moments[1])
        #expect(RailLayout.step(from: moments[0], now: start, moments: moments, forward: false) == nil)
        #expect(RailLayout.step(from: nil, now: start, moments: [], forward: true) == nil)
    }
}
