import Foundation
import HeadroomKit
import SwiftUI

extension HubStateConnected {
    /// Nil while the app reaches the hub through the internet. That way is only for the apps.
    var dashboard: URL? { outside == nil ? HubTexts.dashboard(address) : nil }
}

/// What every Apple app says about a hub in the same words.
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

    /// How many spare resets there are: "1 ready, 2 queued".
    static func spareResets(_ resets: AccountResetsUi) -> String {
        resets.queued > 0
            ? String(localized: "\(resets.availableNow) ready, \(resets.queued) queued")
            : String(localized: "\(resets.availableNow) ready")
    }

    /// Why a sign-in to ZCode or Cursor failed, when it is something that only a hub can say.
    static func signInError(_ id: String) -> LocalizedStringKey? {
        switch id {
        case "hub", "hubNetwork", "unsafePage", "notSaved", "notRead": Texts.signInError(id)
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

/// The number from the dashboard, while the user types or pastes it.
enum HubDigits {
    static func only(_ text: String) -> String { text.filter { $0.isASCII && $0.isNumber } }

    /// What stays of `text` in the field. A field that rewrites its text loses the digits that the
    /// user types at that moment. So text that can be right stays as it is, with or without a space.
    static func kept(_ text: String, count: Int) -> String {
        let digits = only(text)
        let isFine = digits.count <= count && text.allSatisfy { $0 == " " || only(String($0)) != "" }
        return isFine ? text : String(digits.prefix(count))
    }
}
