import SwiftUI

extension EnvironmentValues {
    @Entry var collapsedAccount: AccountLayout?
    @Entry var detailBounds = CGRect.zero
    @Entry var openingAccount = false
}

/// The navigation stack owns the card zoom and the back gesture. Its content unfolds separately.
struct AccountZoom: ViewModifier {
    let link: AccountLink
    let namespace: Namespace.ID
    @Environment(\.headroomReduceMotion) private var reduced
    @State private var expanded = false
    @State private var settled = false

    func body(content: Content) -> some View {
        let animate = link.layout != nil && !reduced
        GeometryReader { proxy in
            // The zoom scales the whole screen, bars included, so measure from its top edge rather
            // than below the navigation bar. This also stays put while the large title collapses.
            let frame = proxy.frame(in: .global), insets = proxy.safeAreaInsets
            content
                .environment(\.detailBounds, CGRect(
                    x: frame.minX - insets.leading, y: frame.minY - insets.top,
                    width: frame.width + insets.leading + insets.trailing,
                    height: frame.height + insets.top + insets.bottom))
                .environment(\.collapsedAccount, expanded || reduced ? nil : link.layout)
                .environment(\.openingAccount, animate && !settled)
        }
        .background {
            if animate {
                ZoomLifecycle { appearing in
                    // Arrive with a playful overshoot; leave without one so swipe-back stays crisp.
                    withAnimation(appearing ? .spring(duration: 0.55, bounce: 0.32) : .snappy(duration: 0.22)) {
                        expanded = appearing
                    } completion: {
                        if appearing { settled = true }
                    }
                }
            }
        }
        .modifier(SharedZoom(source: link.source, namespace: namespace))
    }
}

/// SwiftUI's onDisappear runs after the zoom. Observe the pop while it's still animating,
/// and leave the detail expanded if the user cancels a swipe back.
private struct ZoomLifecycle: UIViewControllerRepresentable {
    let update: (Bool) -> Void

    func makeUIViewController(context: Context) -> Observer { Observer() }

    func updateUIViewController(_ observer: Observer, context: Context) {
        observer.update = update
    }

    final class Observer: UIViewController {
        var update: ((Bool) -> Void)?

        override func viewIsAppearing(_ animated: Bool) {
            super.viewIsAppearing(animated)
            // Let the list lay out its first rows before moving them into place.
            Task { @MainActor in self.update?(true) }
        }

        override func viewWillDisappear(_ animated: Bool) {
            super.viewWillDisappear(animated)
            guard let coordinator = transitionCoordinator, let navigationController,
                  coordinator.viewController(forKey: .to) === navigationController.topViewController else { return }
            if coordinator.isInteractive {
                coordinator.notifyWhenInteractionChanges { [weak self] context in
                    if !context.isCancelled { self?.update?(false) }
                }
            } else {
                update?(false)
            }
        }
    }
}

private struct AccountDestination: ViewModifier {
    let element: AccountLayout.Element
    @Environment(\.collapsedAccount) private var layout
    @Environment(\.detailBounds) private var bounds

    func body(content: Content) -> some View {
        let target = layout?.frame(for: element, in: bounds.size)?.offsetBy(dx: bounds.minX, dy: bounds.minY)
        content.visualEffect { view, proxy in
            let frame = proxy.frame(in: .global)
            let start = target ?? frame
            let y: CGFloat = switch element {
            case .meter, .pace: 0
            default: start.midY - frame.midY
            }
            return view
                .scaleEffect(x: start.width / max(1, frame.width), y: start.height / max(1, frame.height))
                .offset(x: start.midX - frame.midX, y: y)
        }
        // Elements land one after another on the way in, and leave together.
        .transaction(value: layout == nil) { transaction in
            if layout == nil { transaction.animation = transaction.animation?.delay(arrivalDelay) }
        }
    }

    private var arrivalDelay: Double {
        switch element {
        case .badge: 0
        case .percent: 0.035
        case .meter: 0.05
        case .caption: 0.07
        case .pace: 0.09
        }
    }
}

extension View {
    func accountDestination(_ element: AccountLayout.Element) -> some View {
        modifier(AccountDestination(element: element))
    }
}
