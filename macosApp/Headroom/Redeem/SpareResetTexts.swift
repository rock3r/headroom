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
}
