import AppKit
import SwiftUI

/// Colours that stay readable on Headroom's surfaces, in light and in dark.
enum Ink {
    /// The surface that text and icons have the hardest time on: an open row over a mixed backdrop.
    static func surface(_ scheme: ColorScheme) -> NSColor { NSColor(srgbRed: 1, green: 1, blue: 1, alpha: 1).scaled(scheme == .dark ? 0.24 : 0.88) }

    /// The red of a limit in trouble.
    static func alarm(_ scheme: ColorScheme) -> Color {
        scheme == .dark ? Color(.sRGB, red: 1, green: 0.54, blue: 0.5) : Color(.sRGB, red: 0.74, green: 0.07, blue: 0.07)
    }

    /// `color` when it stands out from `surface` by at least `ratio`, or else the nearest darker or
    /// lighter shade of it that does. A yellow accent is fine as a fill, but no colour to write in.
    static func readable(_ color: NSColor, on surface: NSColor, ratio: Double) -> NSColor {
        guard let color = color.usingColorSpace(.sRGB) else { return color }
        let end: NSColor = surface.luminance > 0.18 ? .black : .white
        for step in 0 ... 20 {
            let shade = color.blended(withFraction: Double(step) / 20, of: end)?.usingColorSpace(.sRGB) ?? color
            if contrast(shade, surface) >= ratio { return shade }
        }
        return end
    }

    /// The contrast of two colours as WCAG measures it, from 1 to 21.
    static func contrast(_ one: NSColor, _ other: NSColor) -> Double {
        let (low, high) = (min(one.luminance, other.luminance), max(one.luminance, other.luminance))
        return (high + 0.05) / (low + 0.05)
    }

    static func accent(_ scheme: ColorScheme, ratio: Double) -> NSColor {
        var accent = NSColor.controlAccentColor
        NSAppearance(named: scheme == .dark ? .darkAqua : .aqua)?.performAsCurrentDrawingAppearance {
            accent = NSColor.controlAccentColor.usingColorSpace(.sRGB) ?? accent
        }
        return readable(accent, on: surface(scheme), ratio: ratio)
    }
}

/// The user's accent colour for icons, marks and focus rings, and with a `ratio` of 4.5 for text.
struct AccentInk: ShapeStyle {
    var ratio = 3.2

    func resolve(in environment: EnvironmentValues) -> Color {
        Color(nsColor: Ink.accent(environment.colorScheme, ratio: ratio))
    }
}

/// What goes on a fill of the accent colour.
struct OnAccentInk: ShapeStyle {
    func resolve(in environment: EnvironmentValues) -> Color {
        let accent = NSColor.controlAccentColor.usingColorSpace(.sRGB) ?? .systemBlue
        return Ink.contrast(.white, accent) >= 3 ? .white : .black.opacity(0.85)
    }
}

/// The red of a limit in trouble and of an error, dark enough to read.
struct AlarmInk: ShapeStyle {
    func resolve(in environment: EnvironmentValues) -> Color { Ink.alarm(environment.colorScheme) }
}

extension ShapeStyle where Self == Color {
    /// Small text that matters less, on glass: darker than the system's secondary text, which `Text`
    /// takes whatever the panel says.
    static var quietInk: Color { .primary.opacity(0.74) }
}

extension ShapeStyle where Self == AccentInk {
    static var accentInk: AccentInk { AccentInk() }
}

extension ShapeStyle where Self == AlarmInk {
    static var alarmInk: AlarmInk { AlarmInk() }
}

private extension NSColor {
    func scaled(_ factor: Double) -> NSColor {
        NSColor(srgbRed: redComponent * factor, green: greenComponent * factor, blue: blueComponent * factor, alpha: 1)
    }
}

extension NSColor {
    var luminance: Double {
        guard let color = usingColorSpace(.sRGB) else { return 0 }
        func linear(_ part: Double) -> Double { part <= 0.04045 ? part / 12.92 : pow((part + 0.055) / 1.055, 2.4) }
        return 0.2126 * linear(color.redComponent) + 0.7152 * linear(color.greenComponent) + 0.0722 * linear(color.blueComponent)
    }
}
