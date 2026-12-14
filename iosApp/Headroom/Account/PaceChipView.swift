import HeadroomKit
import SwiftUI

/// "5 pts over pace", "On pace" or "Just reset", as the Android pace chip.
struct PaceChipView: View {
    let window: WindowUi
    @Environment(\.quotaPalette) private var palette

    var body: some View {
        if let chip = window.paceChip {
            HStack(spacing: 5) {
                Image(systemName: symbol(chip)).accessibilityHidden(true)
                Text(text(chip))
            }
            .alloFont(.caption, weight: 700)
            .padding(.horizontal, 9)
            .padding(.vertical, 5)
            .foregroundStyle(chip == "over" ? palette.onHighlight : palette.ink)
            .background(chip == "over" ? palette.highlight : palette.hero, in: .rect(cornerRadius: 9))
        }
    }

    private func text(_ chip: String) -> LocalizedStringKey {
        let points = Int(window.pacePoints)
        return switch chip {
        case "over": points == 1 ? "1 pt over pace" : "\(points) pts over pace"
        case "under": points == 1 ? "1 pt under pace" : "\(points) pts under pace"
        case "justReset": "Just reset"
        default: "On pace"
        }
    }

    private func symbol(_ chip: String) -> String {
        switch chip {
        case "over": "arrow.up.right"
        case "under": "arrow.down.right"
        case "justReset": "arrow.counterclockwise"
        default: "checkmark"
        }
    }
}
