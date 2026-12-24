import AppKit
import SwiftUI

/// A button for something that cannot be undone: it fills while you hold it, and acts when it is
/// full. Letting go drains it. The keyboard and VoiceOver press it twice instead.
struct HoldToConfirmButton: View {
    let title: LocalizedStringKey
    /// The title once the keyboard pressed it once.
    let armedTitle: LocalizedStringKey
    /// Spoken without "Hold": VoiceOver has no hold, it presses twice.
    var accessibleTitle: LocalizedStringKey = "Use spare reset"
    let tint: Color
    let action: () -> Void

    @State private var gesture = HoldGesture()
    @State private var fill = 0.0
    @State private var size = CGSize.zero
    /// SwiftUI sets it back by itself, also when it cancels the drag without telling.
    @GestureState private var isPressed = false
    @FocusState private var isFocused: Bool
    @Environment(\.calm) private var calm
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.showsFocus) private var showsFocus

    var body: some View {
        label
            .foregroundStyle(.primary)
            .background {
                Capsule().fill(tint.opacity(0.2))
                filled { Capsule().fill(tint) }
            }
            .overlay {
                // The same words again over the filled part, in a colour that reads on it.
                filled { label.foregroundStyle(colorScheme == .dark ? Color.black : .white) }
                    .accessibilityHidden(true)
            }
            .overlay {
                Capsule().strokeBorder(tint.opacity(0.45), lineWidth: 1)
            }
            .contentShape(.capsule)
            .overlay { if isFocused, showsFocus { Capsule().strokeBorder(.accentInk, lineWidth: 2).padding(-3) } }
            .scaleEffect(gesture.isHolding && !calm ? 0.98 : 1)
            .animation(Motion.press, value: gesture.isHolding)
            .opacity(isEnabled ? 1 : 0.5)
            .onGeometryChange(for: CGSize.self, of: \.size) { size = $0 }
            .gesture(hold, isEnabled: isEnabled)
            .focusable(isEnabled)
            .focused($isFocused)
            .onChange(of: isPressed) { _, pressed in if !pressed { gesture.cancel() } }
            .onChange(of: isFocused) { _, focused in if !focused { gesture.disarm() } }
            .onChange(of: isEnabled) { gesture.disarm() }
            .onChange(of: isArmed) { _, armed in announce(armed: armed) }
            // Only a new press counts: a key held down must not confirm by repeating.
            .onKeyPress(keys: [.return, .space], phases: .down) { _ in
                activate()
                return .handled
            }
            .task(id: gesture.phase) { await waitForDeadline() }
            .onChange(of: gesture.phase) { _, phase in animateFill(phase) }
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(isArmed ? Text(armedTitle) : Text(accessibleTitle))
            // The pointer holds, so what it reads here never mentions the other way.
            .help("Hold until the button is full")
            .accessibilityHint("Press twice to confirm")
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { activate(spoken: true) }
    }

    private var label: some View {
        Text(words)
            .font(.system(size: 12, weight: .semibold))
            .lineLimit(1)
            .minimumScaleFactor(0.8)
            .contentTransition(.opacity)
            .animation(Motion.swap, value: gesture.phase)
            .padding(.horizontal, 12)
            .frame(maxWidth: .infinity, minHeight: CardButtonStyle.height)
    }

    private var words: LocalizedStringKey {
        switch gesture.phase {
        case .holding: "Keep holding"
        case .hinting: "Hold it longer"
        case .armed: armedTitle
        case .idle, .confirmed: title
        }
    }

    private var isArmed: Bool {
        if case .armed = gesture.phase { true } else { false }
    }

    /// What shows as far as the button is full. With less motion it fades in instead of growing.
    private func filled(@ViewBuilder _ content: () -> some View) -> some View {
        content()
            .mask(alignment: .leading) {
                Rectangle().scaleEffect(x: calm ? 1 : fill, anchor: .leading)
            }
            .opacity(calm ? fill : 1)
            .allowsHitTesting(false)
    }

    private var hold: some Gesture {
        DragGesture(minimumDistance: 0)
            .updating($isPressed) { _, pressed, _ in pressed = true }
            .onChanged { drag in
                let inside = CGRect(origin: .zero, size: size).insetBy(dx: -12, dy: -12).contains(drag.location)
                if !inside {
                    gesture.cancel()
                } else if drag.translation == .zero {
                    gesture.press(at: now)
                }
            }
            .onEnded { _ in
                if gesture.release(at: now) { confirm() }
            }
    }

    private func activate(spoken: Bool = false) {
        guard isEnabled else { return }
        if gesture.activate(at: now, spoken: spoken) { confirm() }
    }

    private func waitForDeadline() async {
        while let deadline = gesture.deadline {
            let wait = deadline - now
            if wait > 0 {
                try? await Task.sleep(for: .seconds(wait))
                if Task.isCancelled { return }
            }
            if gesture.tick(at: now) {
                confirm()
                return
            }
        }
    }

    private func confirm() {
        NSHapticFeedbackManager.defaultPerformer.perform(.levelChange, performanceTime: .now)
        action()
    }

    private func animateFill(_ phase: HoldGesture.Phase) {
        switch phase {
        case .holding:
            // Linear, as it is a clock: the fill is how long there is still to hold.
            withAnimation(.linear(duration: gesture.duration)) { fill = 1 }
        case .confirmed:
            withAnimation(Motion.press) { fill = 1 }
        default:
            withAnimation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.2)) { fill = 0 }
        }
    }

    /// VoiceOver does not read a label that changes under its cursor.
    private func announce(armed: Bool) {
        guard gesture.phase != .confirmed else { return }
        AccessibilityNotification.Announcement(armed ? String(localized: "Press again to confirm") : String(localized: "Not used")).post()
    }

    /// It goes on while the Mac sleeps, so a press from before does not count after.
    private var now: TimeInterval { Self.start.duration(to: .now) / .seconds(1) }

    private static let start = ContinuousClock.now
}
