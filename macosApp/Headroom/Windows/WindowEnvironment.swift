import SwiftUI

/// What every window's content needs: less motion when the user asked macOS for it.
struct WindowEnvironment: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var reduceMotion

    func body(content: Content) -> some View {
        content.environment(\.calm, reduceMotion || Motion.isReduced)
    }
}
