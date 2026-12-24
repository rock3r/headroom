import AppKit

/// What a key does in the panel.
enum PanelKey: Equatable {
    case back
    case nextRow, previousRow
    case activate
    /// An hour along the timeline.
    case later, sooner
    case nextReset, previousReset
    case refresh, copy, settings, addAccount, quit, close

    init?(keyCode: UInt16, characters: String?, modifiers: NSEvent.ModifierFlags) {
        let modifiers = modifiers.intersection([.command, .option, .control, .shift])
        if modifiers == .command {
            switch characters?.lowercased() {
            case "r": self = .refresh
            case "c": self = .copy
            case ",": self = .settings
            case "n": self = .addAccount
            case "q": self = .quit
            case "w": self = .close
            default: return nil
            }
            return
        }
        if modifiers == .option {
            switch keyCode {
            case 124: self = .nextReset
            case 123: self = .previousReset
            default: return nil
            }
            return
        }
        guard modifiers.isEmpty else { return nil }
        switch keyCode {
        case 53: self = .back
        case 125: self = .nextRow
        case 126: self = .previousRow
        case 124: self = .later
        case 123: self = .sooner
        case 36, 76, 49: self = .activate
        default: return nil
        }
    }
}
