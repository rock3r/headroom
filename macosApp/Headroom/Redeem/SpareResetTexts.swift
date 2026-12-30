import HeadroomKit
import SwiftUI

/// What only the Mac app says about the spare resets that the user can spend. The other words are
/// the ones of the iOS app.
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
        case "hubAway": "No spare reset was used, so you can try again."
        case "changed": "No spare reset was used. Look at the new numbers before you decide again."
        default: RedeemTexts.outcomeBody(finished, provider: provider)
        }
    }
}
