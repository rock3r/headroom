import SwiftUI

/// Resolve anchors inside the label, before navigation moves the detail to its own hierarchy.
struct AccountNavigationLink<Label: View>: View {
    let link: AccountLink
    let namespace: Namespace.ID
    var cornerRadius = 0.0
    @ViewBuilder let label: Label
    @State private var layout: AccountLayout?
    @Environment(\.headroomReduceMotion) private var reduced
    @Environment(\.quotaPalette) private var palette

    var body: some View {
        NavigationLink(value: destination) {
            label
                .backgroundPreferenceValue(AccountAnchors.self) { anchors in
                    if !reduced {
                        GeometryReader { proxy in
                            let bounds = AccountLayout(size: proxy.size, frames: anchors.mapValues { proxy[$0] })
                            Color.clear.onChange(of: bounds, initial: true) { layout = bounds }
                        }
                    }
                }
                .background {
                    // Keep the native zoom snapshot translucent so it never blanks the row on return.
                    RoundedRectangle(cornerRadius: cornerRadius)
                        .fill((link.showsResets ? palette.hero : palette.surface).opacity(0.15))
                        .matchedTransitionSource(id: link, in: namespace) {
                            $0.clipShape(.rect(cornerRadius: cornerRadius))
                        }
                }
        }
    }

    private var destination: AccountLink {
        var destination = link
        destination.layout = layout
        return destination
    }
}
