import AppKit
import SwiftUI

/// Every animation of the app, so they feel like one hand made them. The rules: short, from rest to
/// rest, never past the value it shows, and nothing that delays the user.
enum Motion {
    /// The panel appears from under its menu bar item, and leaves faster than it came.
    static let panelOpen = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.18)
    static let panelClose = Animation.timingCurve(0.23, 1, 0.32, 1, duration: 0.11)
    static let panelCloseDuration = Duration.milliseconds(110)

    /// A row opens or closes, and everything under it moves along.
    static let expand = Animation.smooth(duration: 0.28)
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
    /// The user asked for less motion, in System Settings or in Headroom's own. Movement goes and
    /// fades stay.
    @Entry var calm = false
    /// Drawn off screen, where glass has nothing to show.
    @Entry var isRendering = false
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
    @State private var hovered = false
    @Environment(\.calm) private var calm
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: size / 2, weight: .medium))
            .foregroundStyle(hovered || isOn ? .primary : .secondary)
            .frame(width: size, height: size)
            .background(.primary.opacity(configuration.isPressed ? 0.14 : hovered ? 0.08 : 0), in: .circle)
            .contentShape(.circle)
            .scaleEffect(configuration.isPressed && !calm ? 0.94 : 1)
            .opacity(isEnabled ? 1 : 0.4)
            .animation(Motion.press, value: configuration.isPressed)
            // In at once, so nothing trails a pointer that only passes by.
            .animation(hovered ? nil : Motion.press, value: hovered)
            .onHover { hovered = $0 }
    }
}

/// A small button with words, for the panel. The system's own takes its colours from the text
/// around it, and gets too dark there.
struct ChipButtonStyle: ButtonStyle {
    var isProminent = false
    @State private var hovered = false
    @Environment(\.calm) private var calm
    @Environment(\.isEnabled) private var isEnabled

    func makeBody(configuration: Configuration) -> some View {
        configuration.label
            .font(.system(size: 11, weight: .medium))
            .lineLimit(1)
            .fixedSize()
            .foregroundStyle(isProminent ? AnyShapeStyle(.background) : AnyShapeStyle(Color.primary))
            .padding(.horizontal, 10)
            .frame(minHeight: 22)
            .background(Color.primary.opacity(fill(isPressed: configuration.isPressed)), in: .capsule)
            .contentShape(.capsule)
            .scaleEffect(configuration.isPressed && !calm ? 0.97 : 1)
            .opacity(isEnabled ? 1 : 0.4)
            .animation(Motion.press, value: configuration.isPressed)
            .animation(hovered ? nil : Motion.press, value: hovered)
            .onHover { hovered = $0 }
    }

    private func fill(isPressed: Bool) -> Double {
        if isProminent { return isPressed ? 0.75 : hovered ? 0.88 : 1 }
        return isPressed ? 0.2 : hovered ? 0.15 : 0.1
    }
}
