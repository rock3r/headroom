import SwiftUI

/// A red dot on a control that leads to something the user has to do.
struct ActionBadge: ViewModifier {
    let isShown: Bool

    func body(content: Content) -> some View {
        content
            .overlay(alignment: .topTrailing) {
                if isShown { ActionDot().offset(x: 2, y: -2) }
            }
            .accessibilityValue(isShown ? Text("Action needed") : Text(verbatim: ""))
    }
}

struct ActionDot: View {
    var body: some View {
        Circle().fill(.red).frame(width: 9, height: 9).accessibilityHidden(true)
    }
}
