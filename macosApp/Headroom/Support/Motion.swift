import AppKit
import SwiftUI

/// Every animation of the app, so they feel like one hand made them. The rules: short, from rest to
/// rest, never past the value it shows, and nothing that delays the user.
enum Motion {
    /// The user asks macOS for less motion.
    @MainActor static var isReduced: Bool {
        #if DEBUG
        // To look at that without changing the whole Mac.
        if CommandLine.arguments.contains("--reduce-motion") { return true }
        #endif
        return NSWorkspace.shared.accessibilityDisplayShouldReduceMotion
    }

    /// The panel appears from under its menu bar item, and leaves faster than it came.
    static let panelOpen = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.18)
    static let panelClose = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.11)
    static let panelCloseDuration = Duration.milliseconds(110)

    /// A row opens or closes, and everything under it moves along.
    static let expand = Animation.smooth(duration: 0.18)
    /// A bar moves to a new value.
    static let level = Animation.smooth(duration: 0.35)
    /// The rail returns to now or passes a reset, and the bars with it.
    static let release = Animation.smooth(duration: 0.24)
    /// Follows the pointer: short enough to feel attached to it.
    static let track = Animation.interactiveSpring(response: 0.16, dampingFraction: 1)
    /// Buttons, hovers and small swaps of text.
    static let press = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.14)
    static let swap = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.18)

    static let holdToUse = 1.2
}

extension EnvironmentValues {
    /// The user asked macOS for less motion. Movement goes and short fades stay.
    @Entry var calm = false
    /// Drawn off screen, where glass has nothing to show.
    @Entry var isRendering = false
    /// The user moves around with the keyboard, so what has the focus gets a ring.
    @Entry var showsFocus = true
}

/// The ring around a control that has the keyboard's focus. It goes in the control's label or style,
/// follows the shape, and is there for the keyboard only.
struct FocusRing<Outline: InsettableShape>: View {
    let shape: Outline
    /// How far outside the shape it runs. Negative is inside.
    var outset = 2.0
    @Environment(\.isFocused) private var isFocused
    @Environment(\.showsFocus) private var showsFocus

    var body: some View {
        if isFocused, showsFocus { shape.strokeBorder(.accentInk, lineWidth: 2).padding(-outset).allowsHitTesting(false) }
    }
}

extension Animation {
    /// The animation, or nil when things should change without moving.
    func unless(_ calm: Bool) -> Animation? { calm ? nil : self }
}

/// A button that gives under the pointer.
struct PressableStyle: ButtonStyle {
    @Environment(\.calm) private var calm

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .scaleEffect(configuration.isPressed && !calm ? 0.97 : 1)
            .opacity(configuration.isPressed && calm ? 0.7 : 1)
            .animation(Motion.press, value: configuration.isPressed)
    }
}

/// A round icon button that shows a soft disc under the pointer, as in Apple's own panels.
struct IconButtonStyle: ButtonStyle {
    var size = 26.0
    var isOn = false
    /// At work, which it shows in another way: it stays as strong as ever while it is disabled.
    var isBusy = false
    @State private var hovered = false
    @Environment(\.calm) private var calm
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: size / 2, weight: .medium))
            .foregroundStyle(hovered || isOn ? Color.primary : .quietInk)
            .frame(width: size, height: size)
            .background(.primary.opacity(configuration.isPressed ? 0.14 : hovered ? 0.08 : 0), in: .circle)
            .overlay { FocusRing(shape: .circle, outset: 0) }
            .contentShape(.circle)
            .scaleEffect(configuration.isPressed && !calm ? 0.94 : 1)
            .opacity(isEnabled || isBusy ? 1 : 0.4)
            .animation(Motion.press, value: configuration.isPressed)
            .animation(Motion.press, value: isEnabled)
            // In at once, so nothing trails a pointer that only passes by.
            .animation(hovered ? nil : Motion.press, value: hovered)
            .onHover { hovered = $0 }
    }
}

/// A button with words, for the panel. The system's own takes its colours from the text around it,
/// and gets too dark there. This one has the size and the outline of a bordered button.
struct CardButtonStyle: ButtonStyle {
    var isProminent = false
    @State private var hovered = false
    @Environment(\.calm) private var calm
    @Environment(\.isEnabled) private var isEnabled
    @Environment(\.colorScheme) private var colorScheme

    static let height = 28.0

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 12, weight: .medium))
            .lineLimit(1)
            .fixedSize()
            .foregroundStyle(isProminent ? AnyShapeStyle(.background) : AnyShapeStyle(Color.primary))
            .padding(.horizontal, 12)
            .frame(height: Self.height)
            .background(fill, in: .capsule)
            .background(.primary.opacity(shade(isPressed: configuration.isPressed)), in: .capsule)
            .overlay { if !isProminent { Capsule().strokeBorder(.primary.opacity(0.64), lineWidth: 1) } }
            .overlay { FocusRing(shape: .capsule) }
            .contentShape(.capsule)
            .scaleEffect(configuration.isPressed && !calm ? 0.97 : 1)
            .opacity(isEnabled ? 1 : 0.4)
            .animation(Motion.press, value: configuration.isPressed)
            .animation(hovered ? nil : Motion.press, value: hovered)
            .onHover { hovered = $0 }
    }

    /// Lighter than the card, so it looks like something to press.
    private var fill: Color { isProminent ? .clear : .white.opacity(colorScheme == .dark ? 0.12 : 0.75) }

    private func shade(isPressed: Bool) -> Double {
        if isProminent { return isPressed ? 0.75 : hovered ? 0.88 : 1 }
        return isPressed ? 0.16 : hovered ? 0.08 : 0
    }
}
