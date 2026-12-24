import Foundation

/// Where the panel goes: under its menu bar item, and always whole on the item's screen.
enum PanelPlacement {
    /// The gap between the menu bar and the panel.
    static let gap = 6.0
    static let screenMargin = 8.0

    /// Whether the menu bar item has a place. One that is hidden, for want of room or by a menu bar
    /// manager, has no height, and sits in the corner at the bottom of the screen.
    static func isInMenuBar(_ item: CGRect, screen: CGRect) -> Bool {
        item.height > 0 && item.minY > screen.midY && item.maxX > screen.minX && item.minX < screen.maxX
    }

    /// The card's frame, in screen coordinates, where y grows upwards. `anchor` is the menu bar
    /// item, `visible` the screen without its menu bar and Dock.
    static func card(size: CGSize, anchor: CGRect, visible: CGRect) -> CGRect {
        let top = min(anchor.minY, visible.maxY) - gap
        let height = min(size.height, maxHeight(anchor: anchor, visible: visible))
        let lowest = visible.minX + screenMargin
        let highest = max(visible.maxX - screenMargin - size.width, lowest)
        let x = min(max(anchor.midX - size.width / 2, lowest), highest)
        return CGRect(x: x, y: top - height, width: size.width, height: height)
    }

    /// The share of the screen that the panel takes at most. What is longer scrolls.
    static let share = 0.82

    static func maxHeight(anchor: CGRect, visible: CGRect) -> Double {
        let room = min(anchor.minY, visible.maxY) - gap - visible.minY - screenMargin
        return max(min(room, visible.height * share), 200)
    }

    /// The top part of the sheet, as tall as asked or as the sheet is.
    static func fitted(_ sheet: CGRect, to height: Double) -> CGRect {
        sheet.divided(atDistance: height.rounded(.up), from: .maxYEdge).slice
    }

    /// Where on the card's top edge the item is, from 0 to 1, so the card grows out of it.
    static func origin(card: CGRect, anchor: CGRect) -> Double {
        guard card.width > 0 else { return 0.5 }
        return min(max((anchor.midX - card.minX) / card.width, 0), 1)
    }
}
