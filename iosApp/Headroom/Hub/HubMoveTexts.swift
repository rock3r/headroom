import HeadroomKit
import SwiftUI

enum HubMoveTexts {
    /// Why the accounts are still on this device.
    static func reason(_ problem: HubMoveProblem, account: String?) -> LocalizedStringResource {
        let name = account ?? String(localized: "An account")
        return switch problem {
        case .couldnotsave: "Headroom could not save where the move is. Check that this device has free space, then try again."
        case .changed: "The accounts on this device have changed. Check the list, then try again."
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

    /// What the result says about one of its accounts, if anything.
    static func note(_ account: MovedAccountUi, in move: HubMoveUi) -> LocalizedStringKey? {
        note(account) ?? (account.wasOnHub && !move.hadHubAll ? "Already on your hub" : nil)
    }

    /// What is special about an account that the hub has now, if anything.
    static func note(_ account: MovedAccountUi) -> LocalizedStringKey? {
        if account.isUnsure {
            return "Your hub may have this account twice, so it uses no spare resets for it. Check it in the dashboard."
        }
        if let link = account.keptLinks.first {
            return "Your hub kept its own sign-in to \(link == "cursor" ? "Cursor" : "ZCode")."
        }
        return nil
    }
}
