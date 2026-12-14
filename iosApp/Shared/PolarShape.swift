import SwiftUI

/// Soft Material-like shapes as polar curves, as the Android widget draws them:
/// `r(t) = (1 + depth * cos(lobes * t)) / (1 + depth)`.
struct PolarShape: Shape {
    let lobes: Int
    var depth: Double

    var animatableData: Double {
        get { depth }
        set { depth = newValue }
    }

    static func forPercent(_ used: Double) -> PolarShape {
        switch used {
        case 85...: PolarShape(lobes: 4, depth: 0.2)
        case 70...: PolarShape(lobes: 8, depth: 0.12)
        default: PolarShape(lobes: 9, depth: 0.075)
        }
    }

    func path(in rect: CGRect) -> Path {
        var path = Path()
        let center = CGPoint(x: rect.midX, y: rect.midY)
        let radius = min(rect.width, rect.height) / 2
        let steps = max(96, lobes * 16)
        for step in 0 ..< steps {
            let theta = Double(step) / Double(steps) * 2 * .pi
            let r = (1 + depth * cos(Double(lobes) * theta)) / (1 + depth) * radius
            let point = CGPoint(x: center.x + r * sin(theta), y: center.y - r * cos(theta))
            if step == 0 { path.move(to: point) } else { path.addLine(to: point) }
        }
        path.closeSubpath()
        return path
    }
}
