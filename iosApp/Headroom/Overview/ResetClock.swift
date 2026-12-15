import SwiftUI

/// The hands point to the announced reset time in the same time zone as the label.
struct ResetClock: View {
    let date: Date
    @Environment(\.quotaPalette) private var palette
    @Environment(\.calendar) private var calendar

    var body: some View {
        let minutes = Double(calendar.component(.minute, from: date))
        let hours = Double(calendar.component(.hour, from: date)) + minutes / 60
        ZStack {
            PolarShape(lobes: 12, depth: 0.052)
                .fill(palette.accent.opacity(0.15))
                .scaleEffect(1.45)
                .rotationEffect(.degrees(15))
            PolarShape(lobes: 12, depth: 0.052)
                .fill(palette.accent)
            ForEach(0 ..< 12) { index in
                Circle()
                    .fill(palette.contrast.opacity(index.isMultiple(of: 3) ? 1 : 0.55))
                    .frame(width: 4, height: 4)
                    .offset(y: -41)
                    .rotationEffect(.degrees(Double(index) * 30))
            }
            Capsule().fill(palette.highlight)
                .frame(width: 8, height: 26)
                .offset(y: -10)
                .rotationEffect(.degrees(hours * 30))
            Capsule().fill(palette.contrast)
                .frame(width: 5, height: 36)
                .offset(y: -15)
                .rotationEffect(.degrees(minutes * 6))
            Circle().fill(palette.highlight).frame(width: 11, height: 11)
        }
        .frame(width: 116, height: 116)
        .accessibilityHidden(true)
        .allowsHitTesting(false)
    }
}
