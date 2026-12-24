import SwiftUI

/// What every window's content needs: less motion when the user wants it, from either setting.
struct WindowEnvironment: ViewModifier {
    @Environment(\.accessibilityReduceMotion) private var systemReduceMotion
    @Environment(AppModel.self) private var model

    func body(content: Content) -> some View {
        content.environment(\.calm, systemReduceMotion || model.settings?.reduceMotion == true)
    }
}
