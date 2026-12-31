import HeadroomKit
import SwiftUI

/// What a button does about a hub that is in trouble.
enum HubAction: Equatable {
    case tryAgain, newLink, openDashboard, updateHub, openAppSettings, leave, forget, giveUp, hubIsOff

    var title: LocalizedStringKey {
        switch self {
        case .tryAgain: "Try again"
        case .newLink: "Use a new link"
        case .openDashboard: "Open dashboard"
        case .updateHub: "Update hub"
        case .openAppSettings: "Open app settings"
        case .leave: "Leave hub"
        case .forget: "Forget this hub"
        case .giveUp: "Stop waiting"
        case .hubIsOff: "The hub is off for good"
        }
    }
}

/// Something that went wrong with a hub: what it is, and the one thing that helps most. The words are
/// the ones of the Android app.
struct HubTrouble {
    enum Tone {
        /// Somebody may be pretending to be the hub.
        case danger
        /// Something does not work, and the user can put it right.
        case caution
        /// It is over, and nothing is broken.
        case neutral
    }

    var tone: Tone
    var symbol: String?
    let title: LocalizedStringKey
    let detail: LocalizedStringKey
    let main: HubAction
    var quiet: HubAction?

    /// Why a pairing ended.
    static func failure(_ reason: HubFailure, obstacle: HubObstacle?) -> HubTrouble {
        switch reason {
        case .othercertificate: otherCertificate("It shows another certificate than the link says.", quiet: nil)
        case .otherhub: otherHub("This is not the hub from the link.", quiet: nil)
        case .hubtooold: hubTooOld(quiet: .newLink)
        case .apptooold: appTooOld(quiet: .newLink)
        case .linkunknown:
            over("link", "The hub does not know this link",
                 "Links stop working when the hub restarts. Select Add device in the dashboard to make a new one.")
        case .linkexpired:
            over("clock", "This link is too old",
                 "A link works for 10 minutes. Select Add device in the dashboard to make a new one.")
        case .linkused:
            over("link", "This link was used already",
                 "If that was not you, select Refuse in the dashboard. Then make a new link there.")
        case .wrongnumber:
            over("number", "The number was wrong three times",
                 "To be safe, Headroom stopped. Make a new link in the dashboard and use the number that it shows.")
        case .refused:
            over("hand.raised", "The hub did not add this device",
                 "Somebody refused this device in the dashboard. If that was a mistake, make a new link there.")
        case .toolate:
            over("clock", "The number came too late",
                 "The hub waits for 10 minutes. Make a new link in the dashboard to start again.")
        case .couldnotsave:
            HubTrouble(tone: .caution, title: "Headroom could not save the connection",
                       detail: "Check that this device has free space. Then make a new link in the dashboard.",
                       main: .newLink, quiet: .openDashboard)
        default: unreachable(obstacle, quiet: .newLink)
        }
    }

    /// What is wrong with the hub that this device is connected to, or nil.
    static func health(_ health: HubHealth, hubVersion: String, obstacle: HubObstacle?, newVersion: String? = nil) -> HubTrouble? {
        switch health {
        case .othercertificate: otherCertificate("It shows another certificate than before.", quiet: .leave)
        case .otherhub: otherHub("This is not the hub that you connected to.", quiet: .leave)
        case .hubtooold: hubTooOld(hubVersion, newVersion: newVersion, quiet: .leave)
        case .apptooold: appTooOld(quiet: .leave)
        case .removed:
            HubTrouble(tone: .neutral, symbol: "minus.circle", title: "This device was removed from the hub",
                       detail: "Somebody removed it in the hub's dashboard. Connect with a new link to use the hub again.",
                       main: .newLink, quiet: .forget)
        case .unreachable: unreachable(obstacle, quiet: .leave)
        default: nil
        }
    }

    /// What keeps a move from its end, or nil.
    static func move(_ move: HubMoveUi) -> HubTrouble? {
        guard let problem = move.problem else { return nil }
        switch move.step {
        case .asking:
            return HubTrouble(
                tone: .caution, title: "The move is not finished",
                detail: "\(HubMoveTexts.waiting(problem)) It may have your accounts already, so Headroom does not use them. Headroom asks again by itself.",
                main: .tryAgain, quiet: move.canGiveUp ? .giveUp : nil
            )
        case .removing:
            return HubTrouble(
                tone: .caution, title: "Old sign-ins are still on this device",
                detail: "Headroom does not use them any more, but it could not remove them. Check that this device has free space, then try again.",
                main: .tryAgain
            )
        default: return nil
        }
    }

    /// A hub that nobody can ask may still have accounts of these providers.
    static func lost(_ providers: [String]) -> HubTrouble {
        HubTrouble(
            tone: .caution, title: "Headroom does not use some spare resets",
            detail: "You stopped waiting for a hub that may still use your accounts of \(providers.formatted(.list(type: .and))). Until it answers, Headroom leaves the resets of these providers alone.",
            main: .hubIsOff
        )
    }

    /// The new link comes from the dashboard, which is often open on another screen already.
    private static func over(_ symbol: String, _ title: LocalizedStringKey, _ detail: LocalizedStringKey) -> HubTrouble {
        HubTrouble(tone: .neutral, symbol: symbol, title: title, detail: detail, main: .newLink, quiet: .openDashboard)
    }

    // Trying again would only ask the same stranger, and its dashboard could be a trap.

    private static func otherCertificate(_ sign: LocalizedStringResource, quiet: HubAction?) -> HubTrouble {
        HubTrouble(tone: .danger, title: "This may not be your hub",
                   detail: "\(sign) If you have set up the hub again, use a new link. If not, something on the network may be pretending to be your hub.",
                   main: .newLink, quiet: quiet)
    }

    private static func otherHub(_ sign: LocalizedStringResource, quiet: HubAction?) -> HubTrouble {
        HubTrouble(tone: .danger, title: "Another hub answers",
                   detail: "\(sign) If you have set up the hub again, use a new link.",
                   main: .newLink, quiet: quiet)
    }

    private static func hubTooOld(_ version: String? = nil, newVersion: String? = nil, quiet: HubAction) -> HubTrouble {
        if let version, newVersion != nil {
            return HubTrouble(tone: .caution, title: "Your hub is too old",
                              detail: "It has version \(version), and this Headroom needs a newer one. A new version is ready. The hub does not answer for about a minute while it updates.",
                              main: .updateHub, quiet: quiet)
        }
        return HubTrouble(tone: .caution, title: "Your hub is too old",
                          detail: "This Headroom needs a newer hub. Update the hub, then try again.",
                          main: .tryAgain, quiet: quiet)
    }

    private static func appTooOld(quiet: HubAction) -> HubTrouble {
        HubTrouble(tone: .caution, title: "Headroom is too old for this hub",
                   detail: "Update Headroom on this device, then try again.",
                   main: .tryAgain, quiet: quiet)
    }

    private static func unreachable(_ obstacle: HubObstacle?, quiet: HubAction) -> HubTrouble {
        switch obstacle {
        case .offline:
            HubTrouble(tone: .caution, symbol: "wifi.slash", title: "This device has no network",
                       detail: "Connect it to the network of your hub, then try again.", main: .tryAgain, quiet: quiet)
        case .denied:
            HubTrouble(tone: .caution, title: "iOS does not let Headroom reach your hub",
                       detail: "In the app settings, turn on Local Network. Then come back.",
                       // A connected app asks again by itself when the user comes back.
                       main: .openAppSettings, quiet: quiet == .leave ? .leave : .tryAgain)
        case nil:
            HubTrouble(tone: .caution, title: "The hub does not answer",
                       detail: "Check that it is on, that this device is in the same network, and that no firewall blocks it.",
                       main: .tryAgain, quiet: quiet)
        }
    }
}
