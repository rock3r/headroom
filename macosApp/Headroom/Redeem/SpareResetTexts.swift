import HeadroomKit
import SwiftUI

/// What the Mac app says about the resets that the user can spend. It calls them "spare resets", as
/// every limit also resets by itself on its day. Where that makes no difference, the words are the
/// ones of the iOS app.
enum SpareResetTexts {
    /// What one reset of `pool` does, as a title: "Refills weekly Fable limit". Nil when it is not known.
    static func title(_ pool: ResetPoolUi) -> String? {
        switch pool.scope {
        case "codex": return String(localized: "Refills 5-hour and weekly limits")
        case "codexMonthly": return String(localized: "Refills monthly limit")
        case "grok", "zaiWeek": return String(localized: "Refills weekly limit")
        case "zaiFiveHour": return String(localized: "Refills 5-hour limit")
        case "windows" where !pool.scopeWindowIds.isEmpty:
            // The sentence without its "your".
            return String(localized: "Refills \(RedeemTexts.refills(pool.scopeWindowIds).replacing("your ", with: ""))")
        default: return nil
        }
    }

    /// How many there are: "1 ready, 2 queued".
    static func summary(_ resets: AccountResetsUi) -> String {
        resets.queued > 0
            ? String(localized: "\(resets.availableNow) ready, \(resets.queued) queued")
            : String(localized: "\(resets.availableNow) ready")
    }

    static func outcomeTitle(_ id: String) -> LocalizedStringKey {
        switch id {
        case "noCredit": "No spare resets left"
        case "ineligible": "Spare reset no longer available"
        case "unsupported": "Spare resets are not available"
        case "hubAway": "Your hub does not answer"
        case "changed": "Your spare resets have changed"
        default: RedeemTexts.outcomeTitle(id)
        }
    }

    /// The hub does not let this Mac renew its sign-in to ZCode.
    static var zCodeOnHub: LocalizedStringKey {
        "ZCode no longer accepts the sign-in on your hub. No spare reset was used. Sign in to ZCode again in the dashboard of your hub."
    }

    static func outcomeBody(_ finished: RedeemUiFinished, provider: String) -> LocalizedStringKey {
        switch finished.outcome {
        case "success":
            finished.resetsLeft.map { left in
                left.intValue == 0 ? "No spare resets left." : "\(Words.spareResets(left.int32Value)) left."
            } ?? ""
        case "nothingToReset": "Your usage is already low, so your spare reset was not used."
        case "noCredit": "You have no spare resets to use right now."
        case "ineligible": "This spare reset cannot be used any more. Nothing was used."
        case "signInAgain": "\(provider) no longer accepts your sign-in. Sign in again, then try the spare reset."
        case "unsupported": "This account cannot use spare resets."
        case "hubAway": "No spare reset was used, so you can try again."
        case "changed": "No spare reset was used. Look at the new numbers before you decide again."
        case "cooldown", "unconfirmed", "rateLimited": RedeemTexts.outcomeBody(finished, provider: provider)
        default: "Something went wrong with \(provider). No spare reset was used, so you can try again."
        }
    }

    static func answerTitle(_ id: String) -> LocalizedStringKey {
        switch id {
        case "granted": "You got a spare reset"
        case "notYet": "No spare reset yet"
        case "unsupported": "Spare resets are not available"
        default: RedeemTexts.answerTitle(id)
        }
    }

    static func answerBody(_ id: String, provider: String) -> LocalizedStringKey {
        switch id {
        case "signInAgain": "\(provider) no longer accepts your sign-in. Sign in again, then ask for a spare reset."
        case "notYet": "\(provider) gives spare resets off-peak, and only once your usage is high enough."
        case "unsupported": "This account cannot use spare resets."
        default: RedeemTexts.answerBody(id, provider: provider)
        }
    }
}
