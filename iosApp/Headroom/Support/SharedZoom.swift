import SwiftUI

extension EnvironmentValues {
    @Entry var headroomReduceMotion = false
}

/// Both the system and Headroom's own motion preference apply to pushes and sheets.
struct SharedZoom<ID: Hashable>: ViewModifier {
    let source: ID
    let namespace: Namespace.ID
    @Environment(\.headroomReduceMotion) private var reduced
    @State private var reducedOnOpen: Bool?

    func body(content: Content) -> some View {
        // AnyNavigationTransition and .crossFade come with the iOS 27 SDK; Xcode 26 builds keep the fallback.
        #if compiler(>=6.4)
        if #available(iOS 27, *) {
            content.navigationTransition(reduced
                ? AnyNavigationTransition(.crossFade)
                : AnyNavigationTransition(.zoom(sourceID: source, in: namespace)))
        } else {
            fallback(content)
        }
        #else
        fallback(content)
        #endif
    }

    /// Before iOS 27, switching between the zoom and no transition swaps the screen's view type, which
    /// rebuilds it. Keep the choice made when the screen opened, so toggling Reduce Motion in Settings
    /// doesn't reset Settings itself, or cancel a sign-in.
    private func fallback(_ content: Content) -> some View {
        Group {
            if reducedOnOpen ?? reduced {
                content
            } else {
                content.navigationTransition(.zoom(sourceID: source, in: namespace))
            }
        }
        .onAppear { reducedOnOpen = reducedOnOpen ?? reduced }
    }
}
