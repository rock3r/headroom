import AppKit
import HeadroomKit

/// Draws the menu bar item. The images are templates, so macOS gives them the right colour on any
/// wallpaper, and while the item is pressed.
enum StatusImage {
    private static let height = 18.0

    static func image(for content: StatusContent) -> NSImage {
        switch content {
        case .mark: mark(size: 18)
        case let .skyline(columns): skyline(columns)
        case let .account(provider?, _): logo(provider)
        case .account: mark(size: 14)
        }
    }

    /// The width of the skyline of `count` columns.
    static func skylineWidth(_ count: Int) -> Double {
        Double(count) * column(count) + Double(max(count - 1, 0)) * Metrics.gap + 2 * Metrics.margin
    }

    /// One or two columns are wider, so they do not get lost in the menu bar.
    private static func column(_ count: Int) -> Double { count < 3 ? 5.5 : 4 }

    private enum Metrics {
        static let gap = 2.5
        static let margin = 1.0
        static let columnHeight = 13.0
        static let bottom = 2.5
        static let radius = 1.5
        /// The dot of a column in trouble, and the room under the column's shorter end.
        static let dot = 2.75
        static let dotGap = 1.5
    }

    private static func skyline(_ columns: [Column]) -> NSImage {
        let width = column(columns.count)
        return template(width: skylineWidth(columns.count)) {
            for (index, column) in columns.enumerated() {
                let x = Metrics.margin + Double(index) * (width + Metrics.gap)
                // A column in trouble stands on a dot, like an exclamation mark: it says "look here"
                // without a colour.
                let lift = column.isInTrouble && !column.stale ? Metrics.dot + Metrics.dotGap : 0
                let track = CGRect(x: x, y: Metrics.bottom + lift, width: width, height: Metrics.columnHeight - lift)
                if lift > 0 {
                    NSColor.black.setFill()
                    NSBezierPath(ovalIn: CGRect(x: track.midX - Metrics.dot / 2, y: Metrics.bottom, width: Metrics.dot, height: Metrics.dot)).fill()
                }
                let shape = NSBezierPath(roundedRect: track, xRadius: Metrics.radius, yRadius: Metrics.radius)
                NSColor.black.withAlphaComponent(column.stale ? 0.18 : 0.3).setFill()
                shape.fill()
                guard !column.stale, column.level > 0 else { continue }
                // Never so little that it looks empty, nor so much that it looks full.
                let filled = min(max(column.level, 0.12), column.level < 1 ? 0.92 : 1) * track.height
                NSGraphicsContext.saveGraphicsState()
                shape.addClip()
                NSColor.black.setFill()
                CGRect(x: x, y: track.minY, width: width, height: filled).fill()
                NSGraphicsContext.restoreGraphicsState()
            }
        }
    }

    /// The app icon's ring, with the headroom left open.
    private static func mark(size: Double) -> NSImage {
        template(width: size) {
            let unit = size / 18
            let centre = CGPoint(x: size / 2, y: height / 2)
            arc(centre: centre, radius: 5.75 * unit, width: 2.4 * unit, fraction: 0.75).stroke()
            let dot = 3.2 * unit
            NSBezierPath(ovalIn: CGRect(x: centre.x - dot / 2, y: centre.y - dot / 2, width: dot, height: dot)).fill()
        }
    }

    /// A provider's logo, as large as the text beside it needs.
    private static func logo(_ provider: ProviderUi) -> NSImage {
        let side = 15.0
        let path = NSBezierPath(cgPath: ProviderLogo(provider: provider).path(in: CGRect(x: 0, y: 0, width: side, height: side)).cgPath)
        // SVG paths count down from the top.
        path.transform(using: AffineTransform(m11: 1, m12: 0, m21: 0, m22: -1, tX: 0.5, tY: (height + side) / 2))
        return template(width: side + 1) { path.fill() }
    }

    /// An arc from twelve o'clock, clockwise.
    private static func arc(centre: CGPoint, radius: Double, width: Double, fraction: Double) -> NSBezierPath {
        let path = NSBezierPath()
        path.appendArc(withCenter: centre, radius: radius, startAngle: 90, endAngle: 90 - 360 * fraction, clockwise: true)
        path.lineWidth = width
        path.lineCapStyle = fraction < 1 ? .round : .butt
        return path
    }

    private static func template(width: Double, draw: @escaping () -> Void) -> NSImage {
        let image = NSImage(size: CGSize(width: width, height: height), flipped: false) { _ in
            NSColor.black.setFill()
            NSColor.black.setStroke()
            draw()
            return true
        }
        image.isTemplate = true
        return image
    }
}
