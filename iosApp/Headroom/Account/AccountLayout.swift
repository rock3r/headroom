import SwiftUI

/// Element bounds in the tapped card or reset row, independent of its scroll position.
struct AccountLayout: Hashable {
    enum Element: Hashable {
        case badge, percent, caption, meter(String), pace
    }

    let size: CGSize
    let frames: [Element: CGRect]

    /// The system zoom initially shows a top-aligned, aspect-fill crop of the detail screen.
    /// Undo that crop so each element starts where it was in the row.
    func frame(for element: Element, in screen: CGSize) -> CGRect? {
        guard let frame = frames[element], !frame.isEmpty, size.width > 0, size.height > 0 else { return nil }
        let scale = min(screen.width / size.width, screen.height / size.height)
        return CGRect(x: (screen.width - size.width * scale) / 2 + frame.minX * scale,
                      y: frame.minY * scale,
                      width: frame.width * scale, height: frame.height * scale)
    }
}

struct AccountAnchors: PreferenceKey {
    static let defaultValue: [AccountLayout.Element: Anchor<CGRect>] = [:]

    static func reduce(value: inout Value, nextValue: () -> Value) {
        value.merge(nextValue()) { _, new in new }
    }
}

extension View {
    func accountSource(_ element: AccountLayout.Element) -> some View {
        anchorPreference(key: AccountAnchors.self, value: .bounds) { [element: $0] }
    }
}
