import AppKit

/// What a key does in the panel.
enum PanelKey: Equatable {
    case back
    case selectNext, selectPrevious
    case toggleRow
    case later, sooner
    case refresh, settings, addAccount, quit, close

    init?(keyCode: UInt16, characters: String?, modifiers: NSEvent.ModifierFlags) {
        let modifiers = modifiers.intersection([.command, .option, .control, .shift])
        if modifiers == .command {
            switch characters?.lowercased() {
            case "r": self = .refresh
            case ",": self = .settings
            case "n": self = .addAccount
            case "q": self = .quit
            case "w": self = .close
            default: return nil
            }
            return
        }
        guard modifiers.isEmpty else { return nil }
        switch keyCode {
        case 53: self = .back
        case 125: self = .selectNext
        case 126: self = .selectPrevious
        case 124: self = .later
        case 123: self = .sooner
        case 36, 76, 49: self = .toggleRow
        default: return nil
        }
    }
}
