import HeadroomKit
import SwiftUI

/// The redeem sheet's text for HeadroomKit's ids, worded as in the Android app. It says "spare
/// resets", as every limit also resets by itself on its day.
enum RedeemTexts {
    /// What one reset of `pool` gives back.
    static func scope(_ pool: ResetPoolUi) -> LocalizedStringKey {
        switch pool.scope {
        case "codex": "Resets your current 5-hour and weekly limits."
        case "codexMonthly": "Resets your monthly limit."
        case "grok": "Resets your current weekly usage pool."
        case "zaiFiveHour": "Resets your current 5-hour limit."
        case "zaiWeek": "Resets your current weekly limit."
        case "windows" where !pool.scopeWindowIds.isEmpty:
            "Refills \(refills(pool.scopeWindowIds))."
        default: "Resets your current usage limits."
        }
    }

    /// "your 5-hour session and your weekly limit", from the window ids a reset clears.
    static func refills(_ ids: [String]) -> String {
        let parts = ids.map(clears)
        guard let first = parts.first else { return "" }
        return parts.dropFirst().reduce(first) { all, next in String(localized: "\(all) and \(next)") }
    }

    private static func clears(_ windowId: String) -> String {
        switch windowId {
        case "five_hour": String(localized: "your 5-hour session")
        case "seven_day": String(localized: "your weekly limit")
        case "weekly_limits": String(localized: "your weekly limits")
        case "seven_day_opus": String(localized: "your weekly Opus limit")
        case "seven_day_sonnet": String(localized: "your weekly Sonnet limit")
        case let id where id.hasPrefix(weeklyOf): String(localized: "your weekly \(name(id.dropFirst(weeklyOf.count))) limit")
        default: String(localized: "your \(windowId.replacingOccurrences(of: "_", with: " ")) limit")
        }
    }

    /// What the ids of Claude's weekly limits for one model start with: `weekly_scoped_fable`.
    private static let weeklyOf = "weekly_scoped_"

    private static func name(_ id: Substring) -> String {
        id.prefix(1).uppercased() + id.dropFirst().replacingOccurrences(of: "_", with: " ")
    }

    /// The service a provider's resets need a separate sign-in to, such as Z.AI's ZCode.
    static func signInService(_ providerId: String, providerName: String) -> String {
        providerId == "zai" ? "ZCode" : providerName
    }

    /// Why a pool cannot be used now, or nil when it can.
    static func status(_ id: String) -> LocalizedStringKey? {
        switch id {
        case "queued": "Queued"
        case "paused": "Paused"
        case "waitingForLimit": "At a limit only"
        case "notUsableYet": "Not yet"
        default: nil
        }
    }

    static func outcomeTitle(_ id: String) -> LocalizedStringKey {
        switch id {
        case "success": "Usage reset"
        case "nothingToReset": "Nothing to reset"
        case "noCredit": "No spare resets left"
        case "cooldown": "Another reset is running"
        case "ineligible": "Spare reset no longer available"
        case "unconfirmed": "Not confirmed yet"
        case "rateLimited": "Too many requests"
        case "signInAgain": "Sign in again"
        case "unsupported": "Spare resets are not available"
        case "hubAway": "Your hub does not answer"
        case "changed": "Your spare resets have changed"
        default: "Could not reset"
        }
    }

    static func outcomeBody(_ finished: RedeemUiFinished, provider: String) -> LocalizedStringKey {
        switch finished.outcome {
        case "success":
            if let left = finished.resetsLeft?.intValue {
                switch left {
                case 0: "No spare resets left."
                case 1: "1 spare reset left."
                // Not left to the system, whose grammar makes that "2 spare reset".
                default: "\(left) spare resets left."
                }
            } else {
                ""
            }
        case "nothingToReset": "Your usage is already low, so no spare reset was used."
        case "noCredit": "You have no spare resets to use right now."
        case "cooldown":
            "A spare reset was just started for this account, so nothing was used. Check your usage in a moment."
        case "ineligible": "This spare reset cannot be used any more. Nothing was used."
        case "unconfirmed": unconfirmed(finished, provider: provider)
        case "rateLimited": "\(provider) asked Headroom to slow down. Nothing was used."
        case "signInAgain": "\(provider) no longer accepts your sign-in. Sign in again, then try the spare reset."
        case "unsupported": "This account cannot use spare resets."
        case "hubAway": "No spare reset was used, so you can try again."
        case "changed": "No spare reset was used. Look at the new numbers before you decide again."
        default:
            "Something went wrong with \(provider). No spare reset was used, so you can try again."
        }
    }

    /// What the user can do to find out whether an attempt used its reset.
    private static func unconfirmed(_ finished: RedeemUiFinished, provider: String) -> LocalizedStringKey {
        if finished.canCheckAgain {
            "\(provider) did not confirm the reset, so it may have been used. Check again to find out. Headroom will not send it a second time."
        } else if finished.canTryAgain {
            "\(provider) did not confirm the reset, so it may have been used. Trying again is safe: it can only use the same reset."
        } else {
            "\(provider) did not confirm the reset, so it may have been used. Look at your usage before you use another one."
        }
    }

    /// The hub does not let this device renew its sign-in to ZCode.
    static var zCodeOnHub: LocalizedStringKey {
        "ZCode no longer accepts the sign-in on your hub. No spare reset was used. Sign in to ZCode again in the dashboard of your hub."
    }

    static func answerTitle(_ id: String) -> LocalizedStringKey {
        switch id {
        case "signInAgain": "Sign in again"
        case "granted": "You got a spare reset"
        case "notYet": "No spare reset yet"
        case "throttled": "Too many requests"
        case "unsupported": "Spare resets are not available"
        default: "Could not ask"
        }
    }

    static func answerBody(_ id: String, provider: String) -> LocalizedStringKey {
        switch id {
        case "signInAgain": "\(provider) no longer accepts your sign-in. Sign in again, then ask for a spare reset."
        case "granted": "You can use it now, or keep it for later."
        case "notYet": "\(provider) gives spare resets off-peak, and only once your usage is high enough."
        case "throttled": "\(provider) asked Headroom to slow down. Try again in a while."
        case "unsupported": "This account cannot use spare resets."
        default: "Headroom could not reach \(provider). Try again later."
        }
    }

    static func zCodeError(
        _ id: String,
        otherAccount: String? = nil,
        expectedAccount: String? = nil
    ) -> LocalizedStringKey {
        switch id {
        case "network": "Headroom could not reach ZCode. Check your connection and try again."
        case "expired": "The sign-in to ZCode took too long. Try again."
        case "differentAccount":
            if let otherAccount {
                "That ZCode account is already connected to \(otherAccount). Sign in to the ZCode account for this one."
            } else if let expectedAccount {
                "You signed in to a different account. Sign in as \(expectedAccount) to update this one."
            } else {
                "You signed in to a different ZCode account. Try again with the one for this account."
            }
        default: "The sign-in to ZCode did not work. Try again."
        }
    }
}
