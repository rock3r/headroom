import SwiftUI

/// The leading `fraction` of a capsule, for the used share of a bar.
struct LeadingFraction: Shape {
    var fraction: Double
    var gap = 0.0

    var animatableData: Double {
        get { fraction }
        set { fraction = newValue }
    }

    func path(in rect: CGRect) -> Path {
        let width = max(0, rect.width * min(fraction, 1) - gap)
        return Capsule().path(in: CGRect(x: rect.minX, y: rect.minY, width: width, height: rect.height))
    }
}
