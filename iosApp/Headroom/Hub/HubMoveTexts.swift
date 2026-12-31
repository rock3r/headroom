import HeadroomKit
import SwiftUI

enum HubMoveTexts {
    /// Why the accounts are still on this device.
    static func reason(_ problem: HubMoveProblem, account: String?) -> LocalizedStringResource {
        let name = account ?? String(localized: "An account")
        return switch problem {
        case .couldnotsave: "Headroom could not save where the move is. Check that this device has free space, then try again."
        case .changed: "The accounts on this device have changed since you chose. Look at the list again, then move them."
        case .couldnotread: "\(name): Headroom could not read everything. Try again. If that does not help, leave the hub and sign in to the account again."
        case .unreachable: "The hub did not answer."
        case .incomplete: "Not everything arrived at the hub. Try again."
        case .busy: "\(name): the hub uses a spare reset right now. Try again in a few minutes."
        case .sametwice: "Two of the accounts are the same subscription. Move only one of them."
        case .otherlink: "\(name): a spare reset is not confirmed yet, and it needs the ZCode sign-in of this device. Leave the hub, check that reset, then connect and move again."
        case .notforthishub: "\(name): this hub cannot take it. Update the hub, then try again."
        case .toolate: "The hub waited too long and cancelled the move. Try again."
        default: "The hub did not say what became of the move. Try again."
        }
    }

    /// Why nobody knows yet who has the accounts.
    static func waiting(_ problem: HubMoveProblem) -> LocalizedStringResource {
        switch problem {
        case .unreachable: "Your hub does not answer."
        case .busy: "Your hub is busy with a spare reset."
        default: "Your hub does not say what became of the move."
        }
    }

    /// Which of the moved accounts the hub had before.
    static func known(_ accounts: [MovedAccountUi]) -> LocalizedStringKey? {
        let names = accounts.filter(\.wasOnHub).map(\.name)
        return names.isEmpty ? nil : "Your hub already had \(names.formatted(.list(type: .and))), and keeps its own sign-in."
    }

    /// What is special about an account that the hub has now, if anything.
    static func note(_ account: MovedAccountUi) -> LocalizedStringKey? {
        if account.isUnsure {
            return "Your hub may have this account twice, so it does not use its spare resets. Look at your accounts in the dashboard."
        }
        if let link = account.keptLinks.first {
            return "Your hub had another sign-in to \(link == "cursor" ? "Cursor" : "ZCode"), and has kept its own."
        }
        return nil
    }
}
