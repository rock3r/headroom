import SwiftUI

extension EnvironmentValues {
    @Entry var headroomReduceMotion = false
}

/// Both the system and Headroom's own motion preference apply to pushes and sheets.
struct SharedZoom<ID: Hashable>: ViewModifier {
    let source: ID
    let namespace: Namespace.ID
    @Environment(\.headroomReduceMotion) private var reduced

    func body(content: Content) -> some View {
        if #available(iOS 27, *) {
            content.navigationTransition(reduced
                ? AnyNavigationTransition(.crossFade)
                : AnyNavigationTransition(.zoom(sourceID: source, in: namespace)))
        } else if reduced {
            content
        } else {
            content.navigationTransition(.zoom(sourceID: source, in: namespace))
        }
    }
}
