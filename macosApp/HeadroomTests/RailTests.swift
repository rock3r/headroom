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

    @Test func markersMoveAsideRatherThanCoverEachOther() {
        let places = RailLayout.spread([50, 52, 54, 120], width: 20, in: 0 ... 200)
        #expect(zip(places, places.dropFirst()).allSatisfy { $1 - $0 >= 20 - 1e-9 })
        // The group stays around its moments, and the one beside it does not move.
        #expect(abs((places[0] + places[2]) / 2 - 52) < 1e-9)
        #expect(places[3] == 120)
        #expect(RailLayout.spread([], width: 20, in: 0 ... 200).isEmpty)
    }

    @Test func markersStayOnTheRail() {
        #expect(RailLayout.spread([0, 1], width: 20, in: 9 ... 200) == [9, 29])
        #expect(RailLayout.spread([199, 200], width: 20, in: 0 ... 200) == [180, 200])
        // Too many for the rail: they share it evenly.
        #expect(RailLayout.spread([5, 5, 5, 5, 5], width: 20, in: 0 ... 40) == [0, 10, 20, 30, 40])
    }

    @Test func aTimeStaysClearOfNow() {
        #expect(RailLayout.label(at: 5, width: 40, after: 30, end: 300) == 30 + RailLayout.labelGap + 20)
        #expect(RailLayout.label(at: 150, width: 40, after: 30, end: 300) == 150)
        #expect(RailLayout.label(at: 299, width: 40, after: 30, end: 300) == 280)
        #expect(RailLayout.touches(0 ... 10, 12 ... 20))
        #expect(!RailLayout.touches(0 ... 10, 17 ... 20))
    }

    @Test func arrowsGoFromHourToHour() throws {
        var calendar = Calendar(identifier: .gregorian)
        calendar.timeZone = try #require(TimeZone(identifier: "UTC"))
        // 10:30 on the clock.
        let now = try #require(calendar.date(from: DateComponents(year: 2026, month: 12, day: 24, hour: 10, minute: 30)))
        let end = now.addingTimeInterval(3 * 3600)
        func hour(_ from: Double?, _ forward: Bool) -> Double? {
            RailLayout.hour(from: from.map(now.addingTimeInterval), now: now, end: end, forward: forward, calendar: calendar)?.timeIntervalSince(now)
        }
        #expect(hour(nil, true) == 1800)
        #expect(hour(1800, true) == 5400)
        // From between two hours, to the one before.
        #expect(hour(6000, false) == 5400)
        #expect(hour(5400, false) == 1800)
        #expect(hour(1800, false) == nil)
        #expect(hour(nil, false) == nil)
        // The rail ends.
        #expect(hour(9000, true) == 9000)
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
