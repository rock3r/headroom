import SwiftUI

/// A limit's bar: how much is used, or left, and a tick where an even pace would be. Under a main
/// limit runs a thin line for the session, which can stop the user first. What a bar had and has no
/// more, or will not have, shows as a paler part behind the level.
struct LevelBar: View {
    /// How far a bar is filled, from 0 to 100. The ghost is where it was when the user last looked,
    /// or where it is now while the rail looks ahead.
    struct Value: Equatable {
        var level: Double
        var ghost: Double?
    }

    let value: Value
    var pace: Double?
    let color: Color
    var height = 7.0
    var session: Value?
    var sessionColor: Color?
    /// Nothing is left: the empty bar turns red, as it is the one to notice.
    var isSpent = false
    let animation: Animation?

    var body: some View {
        VStack(spacing: 3) {
            Bar(value: value, pace: pace, color: color, isSpent: isSpent, animation: animation)
                .frame(height: height)
            if let session {
                Bar(value: session, pace: nil, color: sessionColor ?? color, isSpent: false, animation: animation)
                    .frame(height: 3)
            }
        }
        .accessibilityHidden(true)
    }
}

private struct Bar: View {
    let value: LevelBar.Value
    let pace: Double?
    let color: Color
    let isSpent: Bool
    let animation: Animation?
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.colorSchemeContrast) private var contrast

    var body: some View {
        ZStack {
            Capsule().fill(isSpent ? Color.red.opacity(0.3) : .primary.opacity(LevelBar.trackOpacity(colorScheme)))
                .overlay { if contrast == .increased { Capsule().strokeBorder(.primary.opacity(0.6), lineWidth: 0.5) } }
            if let ghost = value.ghost { Level(fraction: ghost / 100).fill(color.opacity(0.35)) }
            Level(fraction: value.level / 100).fill(color)
        }
        .mask { PaceGap(fraction: pace.map { $0 / 100 }, end: value.level / 100).fill(style: FillStyle(eoFill: true)) }
        .overlay {
            if let pace { PaceMark(fraction: pace / 100).fill(.primary.opacity(0.6)) }
        }
        .animation(animation, value: value)
    }
}

extension LevelBar {
    /// The empty part must show: it is the headroom.
    static func trackOpacity(_ scheme: ColorScheme) -> Double { scheme == .dark ? 0.2 : 0.14 }
}

/// The filled part of a bar. A sliver still looks like one: it never gets narrower than it is high.
private struct Level: Shape {
    var fraction: Double

    var animatableData: Double {
        get { fraction }
        set { fraction = newValue }
    }

    func path(in rect: CGRect) -> Path {
        guard fraction > 0 else { return Path() }
        let width = max(rect.width * min(fraction, 1), rect.height)
        return Path(roundedRect: CGRect(x: rect.minX, y: rect.minY, width: width, height: rect.height), cornerRadius: rect.height / 2, style: .continuous)
    }
}

/// The tick is a gap in the bar with a line in it, so it shows on any colour.
private struct PaceMark: Shape {
    let fraction: Double

    func path(in rect: CGRect) -> Path {
        Path(roundedRect: CGRect(x: Self.x(fraction, in: rect) - 0.5, y: rect.minY - 2, width: 1, height: rect.height + 2), cornerRadius: 0.5)
    }

    static func x(_ fraction: Double, in rect: CGRect) -> Double {
        min(max(rect.width * fraction, 2.5), rect.width - 2.5)
    }
}

/// Everything but the gap, when filled by the even-odd rule. Close to the end of the level there is
/// no gap: it would cut off a crumb.
private struct PaceGap: Shape {
    let fraction: Double?
    let end: Double

    func path(in rect: CGRect) -> Path {
        var path = Path(rect)
        if let fraction, abs(fraction - end) * rect.width > 8 {
            path.addRect(CGRect(x: PaceMark.x(fraction, in: rect) - 1.5, y: rect.minY, width: 3, height: rect.height))
        }
        return path
    }
}
