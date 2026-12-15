import SwiftUI

/// Keep the system controls native, but give surfaces and meters tones of the user's palette.
struct QuotaPalette {
    static let defaultSeed = Color(red: 0.23, green: 0.33, blue: 0.84)

    let canvas: Color
    let surface: Color
    let hero: Color
    let ink: Color
    let accent: Color
    let contrast: Color
    let highlight: Color
    let onHighlight: Color
    let secondaryAccent: Color

    init(palette: String?, scheme: ColorScheme) {
        let dark = scheme == .dark
        let custom = Appearance.tint(palette)
        let seed = custom ?? Self.defaultSeed
        let base = dark ? Color.black : .white
        let foreground = dark ? Color.white : .black
        let neutral = seed.mix(with: .gray, by: 0.71)
        canvas = base.mix(with: neutral, by: dark ? 0.20 : 0.05)
        surface = base.mix(with: neutral, by: dark ? 0.36 : 0.16)
        hero = base.mix(with: seed, by: dark ? 0.60 : 0.28)
        ink = seed.mix(with: foreground, by: dark ? 0.84 : 0.48)
        // Bright seeds like Lemon need a darker tone to carry white symbols.
        accent = seed.mix(with: foreground, by: dark ? 0.58 : (custom == nil ? 0 : 0.36))
        contrast = base
        let berry = Color(red: 0.80, green: 0.19, blue: 0.49)
        secondaryAccent = berry.mix(with: foreground, by: dark ? 0.54 : 0.12)
        highlight = base.mix(with: berry, by: dark ? 0.55 : 0.21)
        onHighlight = berry.mix(with: foreground, by: dark ? 0.76 : 0.40)
    }
}

extension EnvironmentValues {
    @Entry var quotaPalette = QuotaPalette(palette: nil, scheme: .light)
}
