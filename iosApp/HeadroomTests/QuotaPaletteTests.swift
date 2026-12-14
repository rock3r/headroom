import SwiftUI
import Testing
@testable import HeadroomApp

struct QuotaPaletteTests {
    @Test(arguments: Appearance.palettes.map(\.id), [ColorScheme.light, .dark])
    func `quota text and indicators stay legible on their backgrounds`(id: String, scheme: ColorScheme) {
        let palette = QuotaPalette(palette: id, scheme: scheme)
        #expect(contrast(palette.ink, palette.hero) >= 4.5)
        #expect(contrast(palette.onHighlight, palette.highlight) >= 4.5)
        #expect(contrast(palette.contrast, palette.accent) >= 4.5)
        #expect(contrast(palette.contrast, palette.secondaryAccent) >= 4.5)
        #expect(contrast(palette.accent, palette.hero) >= 3)
    }

    // WCAG relative luminance uses linear sRGB, before gamma correction.
    private func contrast(_ first: Color, _ second: Color) -> Float {
        func luminance(_ color: Color) -> Float {
            let rgb = color.resolve(in: EnvironmentValues())
            return 0.2126 * rgb.linearRed + 0.7152 * rgb.linearGreen + 0.0722 * rgb.linearBlue
        }
        let a = luminance(first), b = luminance(second)
        return (max(a, b) + 0.05) / (min(a, b) + 0.05)
    }
}
