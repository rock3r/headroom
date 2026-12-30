import HeadroomKit
import SwiftUI

/// What a button does about a hub that is in trouble.
enum HubAction: Equatable {
    case tryAgain, newLink, openDashboard, update, updateHub, openLocalNetwork, leave, forget, giveUp, hubIsOff

    var title: LocalizedStringKey {
        switch self {
        case .tryAgain: "Try Again"
        case .newLink: "Use a New Link"
        case .openDashboard: "Open Dashboard"
        case .update: "Check for Updates…"
        case .updateHub: "Update Hub"
        case .openLocalNetwork: "Open Privacy & Security"
        case .leave: "Leave Hub…"
        case .forget: "Forget This Hub"
        case .giveUp: "Stop Waiting…"
        case .hubIsOff: "The Hub Is Off for Good…"
        }
    }
}

/// Something that went wrong with a hub: what it is, and the one thing that helps most.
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
    static func failure(_ reason: HubFailure, hubVersion: String?, obstacle: HubObstacle?, canUpdate: Bool) -> HubTrouble {
        switch reason {
        case .othercertificate: otherCertificate("It shows another certificate than the link says.", quiet: nil)
        case .otherhub: otherHub("This is not the hub from the link.", quiet: nil)
        case .hubtooold: hubTooOld(hubVersion, quiet: .newLink)
        case .apptooold: appTooOld(canUpdate: canUpdate, quiet: canUpdate ? .tryAgain : .newLink)
        case .linkunknown:
            HubTrouble(tone: .neutral, symbol: "link", title: "The hub does not know this link",
                       detail: "Links stop working when the hub restarts. Select Add device in the dashboard to make a new one.",
                       main: .openDashboard, quiet: .newLink)
        case .linkexpired:
            HubTrouble(tone: .neutral, symbol: "clock", title: "This link is too old",
                       detail: "A link works for 10 minutes. Select Add device in the dashboard to make a new one.",
                       main: .openDashboard, quiet: .newLink)
        case .linkused:
            HubTrouble(tone: .neutral, symbol: "link", title: "This link was used already",
                       detail: "If that was not you, select Refuse in the dashboard. Then make a new link there.",
                       main: .openDashboard, quiet: .newLink)
        case .wrongnumber:
            HubTrouble(tone: .neutral, symbol: "number", title: "The number was wrong three times",
                       detail: "To be safe, Headroom stopped. Make a new link in the dashboard and use the number that it shows.",
                       main: .openDashboard, quiet: .newLink)
        case .refused:
            HubTrouble(tone: .neutral, symbol: "hand.raised", title: "The hub did not add this Mac",
                       detail: "Somebody refused this Mac in the dashboard. If that was a mistake, make a new link there.",
                       main: .openDashboard, quiet: .newLink)
        case .toolate:
            HubTrouble(tone: .neutral, symbol: "clock", title: "The number came too late",
                       detail: "The hub waits for 10 minutes. Make a new link in the dashboard to start again.",
                       main: .openDashboard, quiet: .newLink)
        case .couldnotsave:
            HubTrouble(tone: .caution, title: "Headroom could not save the connection",
                       detail: "Your Keychain did not accept it. Unlock the Keychain, then make a new link in the dashboard.",
                       main: .openDashboard, quiet: .newLink)
        default: unreachable(obstacle, quiet: .newLink)
        }
    }

    /// What is wrong with the hub that this Mac is connected to, or nil.
    static func health(_ health: HubHealth, hubVersion: String, obstacle: HubObstacle?, canUpdate: Bool, newVersion: String? = nil) -> HubTrouble? {
        switch health {
        case .othercertificate: otherCertificate("It shows another certificate than before.", quiet: .leave)
        case .otherhub: otherHub("This is not the hub that you connected to.", quiet: .leave)
        case .hubtooold: hubTooOld(hubVersion, newVersion: newVersion, quiet: .leave)
        case .apptooold: appTooOld(canUpdate: canUpdate, quiet: .leave)
        case .removed:
            HubTrouble(tone: .neutral, symbol: "minus.circle", title: "This Mac was removed from the hub",
                       detail: "Somebody removed it in the hub's dashboard. Connect with a new link to use the hub again.",
                       main: .newLink, quiet: .forget)
        case .unreachable: unreachable(obstacle, quiet: .leave)
        default: nil
        }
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

    private static func hubTooOld(_ version: String?, newVersion: String? = nil, quiet: HubAction) -> HubTrouble {
        if let version, let newVersion {
            return HubTrouble(tone: .caution, title: "Your hub is too old",
                              detail: "It has version \(version), and this Headroom needs a newer one. Version \(newVersion) is ready. The hub does not answer for about a minute while it updates.",
                              main: .updateHub, quiet: quiet)
        }
        return HubTrouble(tone: .caution, title: "Your hub is too old",
                   detail: version.map { "It has version \($0), and this Headroom needs a newer one. Update the hub, then try again." }
                       ?? "This Headroom needs a newer hub. Update the hub, then try again.",
                   main: .tryAgain, quiet: quiet)
    }

    private static func appTooOld(canUpdate: Bool, quiet: HubAction) -> HubTrouble {
        HubTrouble(tone: .caution, title: "Headroom is too old for this hub",
                   detail: "Update Headroom on this Mac, then try again.",
                   main: canUpdate ? .update : .tryAgain, quiet: quiet)
    }

    private static func unreachable(_ obstacle: HubObstacle?, quiet: HubAction) -> HubTrouble {
        switch obstacle {
        case .offline:
            HubTrouble(tone: .caution, symbol: "wifi.slash", title: "This Mac has no network",
                       detail: "Connect it to the network of your hub, then try again.", main: .tryAgain, quiet: quiet)
        case .denied:
            HubTrouble(tone: .caution, title: "macOS does not let Headroom reach your hub",
                       detail: "In System Settings, open Privacy & Security. Choose Local Network there, and turn on Headroom.",
                       // A connected Mac asks again by itself when the user comes back.
                       main: .openLocalNetwork, quiet: quiet == .leave ? .leave : .tryAgain)
        case nil:
            HubTrouble(tone: .caution, title: "The hub does not answer",
                       detail: "Check that it is on, that this Mac is in the same network, and that no firewall blocks it.",
                       main: .tryAgain, quiet: quiet)
        }
    }
}

/// Every trouble looks the same: a symbol, what it is, where the hub is, and the button that helps.
struct HubCard: View {
    let trouble: HubTrouble
    let address: String?
    /// While Headroom tries again.
    var isBusy = false
    /// For the actions that this card cannot do by itself.
    let action: (HubAction) -> Void
    @Environment(\.openURL) private var openURL

    var body: some View {
        Section {
            HStack(alignment: .top, spacing: 14) {
                Image(systemName: symbol)
                    .font(.system(size: 28))
                    .foregroundStyle(ink)
                    .frame(width: 34)
                    .accessibilityHidden(true)
                VStack(alignment: .leading, spacing: 5) {
                    Text(trouble.title)
                        .font(.headline)
                        .accessibilityAddTraits(.isHeader)
                    Text(trouble.detail).foregroundStyle(.quietInk)
                    if let address {
                        Text(verbatim: address)
                            .font(.callout.monospaced())
                            .foregroundStyle(.quietInk)
                            .textSelection(.enabled)
                            .padding(.top, 3)
                    }
                }
                .fixedSize(horizontal: false, vertical: true)
            }
            .frame(maxWidth: .infinity, alignment: .topLeading)
            .padding(.vertical, 4)
            HStack {
                if isBusy { WaitingLine(text: "Asking the hub") }
                Spacer()
                if let quiet = trouble.quiet { button(quiet) }
                button(trouble.main).keyboardShortcut(.defaultAction)
            }
        }
    }

    private func button(_ action: HubAction) -> some View {
        Button(action.title) { perform(action) }
            .disabled(isBusy && action == .tryAgain)
    }

    private func perform(_ action: HubAction) {
        switch action {
        case .openDashboard:
            if let url = address.flatMap(HubTexts.dashboard) { openURL(url) }
        case .openLocalNetwork:
            // macOS 27 has no link to the Local Network page itself, unlike the ones for the camera or the
            // microphone, so this opens the page above it.
            if let url = URL(string: "x-apple.systempreferences:com.apple.settings.PrivacySecurity.extension") { openURL(url) }
        default: self.action(action)
        }
    }

    private var symbol: String {
        if let symbol = trouble.symbol { return symbol }
        return switch trouble.tone {
        case .danger: "exclamationmark.shield.fill"
        case .caution: "exclamationmark.triangle.fill"
        case .neutral: "info.circle"
        }
    }

    private var ink: AnyShapeStyle {
        switch trouble.tone {
        case .danger: AnyShapeStyle(.alarmInk)
        case .caution: AnyShapeStyle(.orange)
        case .neutral: AnyShapeStyle(.quietInk)
        }
    }
}

enum HubTexts {
    static func dashboard(_ address: String) -> URL? { URL(string: "https://\(address)/") }

    static func moved(_ count: Int) -> String {
        count == 1 ? String(localized: "You moved an account to your hub") : String(localized: "You moved \(count) accounts to your hub")
    }

    static func whyCheck(_ count: Int) -> String {
        count == 1
            ? String(localized: "Check its spare resets, so that the hub can use them by itself.")
            : String(localized: "Check their spare resets, so that the hub can use them by itself.")
    }

    /// Why a sign-in to ZCode or Cursor failed, when it is something that only a hub can say.
    static func signInError(_ id: String) -> LocalizedStringKey? {
        switch id {
        case "hub", "hubNetwork", "unsafePage", "notSaved": Texts.signInError(id)
        case "notRead": "You are signed in, but your hub has not sent the new limits yet. Try again."
        default: nil
        }
    }

    static func checked(_ date: Date?, now: Date) -> String {
        guard let date else { return String(localized: "Not checked yet") }
        let minutes = Int(now.timeIntervalSince(date) / 60)
        return switch minutes {
        case ..<1: String(localized: "Checked just now")
        case ..<60: String(localized: "Checked \(minutes) min ago")
        default: String(localized: "Checked \(minutes / 60) h ago")
        }
    }

    static func left(seconds: Int) -> String {
        if seconds > 60 { return String(localized: "\((seconds + 59) / 60) minutes left") }
        return seconds == 1 ? String(localized: "1 second left") : String(localized: "\(seconds) seconds left")
    }
}
