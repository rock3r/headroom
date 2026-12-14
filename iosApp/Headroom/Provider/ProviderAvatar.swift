import HeadroomKit
import SwiftUI

/// Each provider has its own silhouette, like Android's cookies, clover and flower.
struct ProviderAvatar: View {
    let provider: ProviderUi?
    var size = 40.0
    @Environment(\.colorScheme) private var colorScheme

    var body: some View {
        let (shape, color) = badge
        let dark = colorScheme == .dark
        shape
            .fill(dark ? color.mix(with: .white, by: 0.53) : color)
            .rotationEffect(.degrees(provider?.id == "codex" ? 45 : 0))
            .overlay {
                if let provider {
                    ProviderLogo(provider: provider)
                        .fill(dark ? color.mix(with: .black, by: 0.64) : .white)
                        .padding(size * 0.20)
                }
            }
            .frame(width: size, height: size)
            .accessibilityHidden(true)
    }

    private var badge: (PolarShape, Color) {
        switch provider?.id {
        case "claude": (PolarShape(lobes: 12, depth: 0.043), Color(red: 0.80, green: 0.31, blue: 0.20))
        case "codex": (PolarShape(lobes: 4, depth: 0.14), Color(red: 0, green: 0.51, blue: 0.40))
        case "grok": (PolarShape(lobes: 8, depth: 0.15), Color(red: 0.06, green: 0.44, blue: 0.80))
        case "copilot": (PolarShape(lobes: 8, depth: 0.08), Color(red: 0.47, green: 0.33, blue: 0.76))
        case "kimi": (PolarShape(lobes: 9, depth: 0.05), .indigo)
        case "zai": (PolarShape(lobes: 5, depth: 0.065), Color(red: 0, green: 0.48, blue: 0.54))
        case "opencode-go": (PolarShape(lobes: 12, depth: 0.105), Color(red: 0.32, green: 0.48, blue: 0.08))
        case "jetbrains": (PolarShape(lobes: 4, depth: 0.08), Color(red: 0.75, green: 0.18, blue: 0.39))
        case "muse": (PolarShape(lobes: 6, depth: 0.065), Color(red: 0.10, green: 0.41, blue: 0.58))
        default: (PolarShape(lobes: 0, depth: 0), .secondary)
        }
    }
}
