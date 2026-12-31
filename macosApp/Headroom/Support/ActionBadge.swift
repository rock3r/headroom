import SwiftUI

/// A red dot on a control that leads to something the user has to do.
struct ActionBadge: ViewModifier {
    let isShown: Bool
    var offset = CGSize(width: -3, height: 3)

    func body(content: Content) -> some View {
        content
            .overlay(alignment: .topTrailing) {
                if isShown {
                    Circle().fill(.red).frame(width: 7, height: 7).offset(offset).allowsHitTesting(false).accessibilityHidden(true)
                }
            }
            .accessibilityValue(isShown ? Text("Action needed") : Text(verbatim: ""))
    }
}
