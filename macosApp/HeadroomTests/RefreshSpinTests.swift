import AppKit
import Foundation
@testable import HeadroomApp
import SwiftUI
import Testing

/// The refresh icon's turning.
@MainActor
struct RefreshSpinTests {
    private let start = Date(timeIntervalSinceReferenceDate: 1000)

    /// How far it turned, 120 times a second, until a little after its end.
    private func film(_ spin: RefreshSpin, until end: Date) -> [Double] {
        stride(from: 0, through: end.timeIntervalSince(spin.start) + 0.1, by: 1 / 120).map { spin.turns(at: spin.start + $0) }
    }

    @Test(arguments: [0.0, 0.05, 0.3, 0.62, 1.0, 2.345, 7.1])
    func `it ends upright, after a full turn at least`(refresh: Double) throws {
        var spin = RefreshSpin(start: start)
        spin.stop(at: start + refresh)
        let end = try #require(spin.end)
        let turns = spin.turns(at: end)
        #expect(turns >= 1)
        #expect(abs(turns - turns.rounded()) < 1e-9)
        #expect(spin.turns(at: end + 5) == turns)
        #expect(end.timeIntervalSince(start + refresh) < 1.6)
    }

    @Test(arguments: [0.05, 0.62, 2.345])
    func `it never jumps, turns back or changes speed at once`(refresh: Double) throws {
        var spin = RefreshSpin(start: start)
        spin.stop(at: start + refresh)
        let turns = try film(spin, until: #require(spin.end))
        let steps = zip(turns.dropFirst(), turns).map { $0 - $1 }
        #expect(steps.allSatisfy { $0 >= -1e-9 && $0 <= RefreshSpin.speed / 120 + 1e-9 })
        let changes = zip(steps.dropFirst(), steps).map { abs($0 - $1) }
        #expect(changes.allSatisfy { $0 < RefreshSpin.speed / 120 / 10 })
    }

    @Test func `a refresh that starts while it slows down goes on from there`() throws {
        var spin = RefreshSpin(start: start)
        spin.stop(at: start + 1)
        let again = try #require(spin.end) - 0.2
        let angle = spin.turns(at: again).truncatingRemainder(dividingBy: 1)
        let next = spin.restarted(at: again)
        #expect(abs(next.turns(at: again) - angle) < 1e-9)
        #expect(next.end == nil)
    }

    /// The arrowhead makes the symbol taller than its circle, so the middle of its frame is not the
    /// middle of the circle.
    @Test func `the circle stays in place while it turns`() throws {
        let upright = try circle(turns: 0)
        let upsideDown = try circle(turns: 0.5)
        #expect(abs(upright.midX - upsideDown.midX) < 0.15)
        #expect(abs(upright.midY - upsideDown.midY) < 0.15)
    }

    /// The circle of the icon in points: as wide as the ink, and against the side without arrowhead.
    private func circle(turns: Double) throws -> CGRect {
        let scale = 20.0
        let renderer = ImageRenderer(content: RefreshIcon(turns: turns).font(.system(size: 13, weight: .medium)).frame(width: 26, height: 26))
        renderer.scale = scale
        let bitmap = NSBitmapImageRep(cgImage: try #require(renderer.cgImage))
        var ink = (minX: Int.max, maxX: 0, minY: Int.max, maxY: 0)
        for y in 0 ..< bitmap.pixelsHigh {
            for x in 0 ..< bitmap.pixelsWide where (bitmap.colorAt(x: x, y: y)?.alphaComponent ?? 0) > 0.5 {
                ink = (min(ink.minX, x), max(ink.maxX, x), min(ink.minY, y), max(ink.maxY, y))
            }
        }
        let width = Double(ink.maxX - ink.minX) / scale
        let y = turns == 0 ? Double(ink.maxY) / scale - width : Double(ink.minY) / scale
        return CGRect(x: Double(ink.minX) / scale, y: y, width: width, height: width)
    }
}
