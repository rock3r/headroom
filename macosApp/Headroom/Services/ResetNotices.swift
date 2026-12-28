import Foundation
import HeadroomKit
import UserNotifications

/// The words of the notifications about resets: the offer of one, and what became of one that
/// Headroom used by itself.
enum ResetNotices {
    static let offerCategory = "resetOffer"
    static let useAction = "useReset"
    /// Marks a notification that leads to the confirmation of a reset.
    static let offerKey = "resetOffer"

    static var category: UNNotificationCategory {
        let use = UNNotificationAction(identifier: useAction, title: String(localized: "Use Spare Reset…"), options: .foreground)
        return UNNotificationCategory(identifier: offerCategory, actions: [use], intentIdentifiers: [])
    }

    static func offer(_ offer: ResetOfferUi) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = String(localized: "\(offer.accountName): \(offer.limits.formatted(.list(type: .and))) used up")
        var lines = [String(localized: "You have a spare reset that brings it back. Use it now?")]
        if offer.limits.count > 1 { lines = [String(localized: "You have a spare reset that brings them back. Use it now?")] }
        if !offer.stillOut.isEmpty {
            lines.append(String(localized: "It does not cover \(offer.stillOut.formatted(.list(type: .and)))."))
        }
        if let back = offer.backAtEpochSeconds?.int64Value {
            lines.append(String(localized: "Without it, you wait until \(Formats.long(Date(epochSeconds: back)))."))
        }
        content.body = lines.joined(separator: " ")
        content.categoryIdentifier = offerCategory
        content.userInfo = ["accountId": offer.accountId, offerKey: true]
        return request(offer.id, content)
    }

    /// What to say about a reset that was about to expire, or nil when there is nothing to say.
    static func outcome(_ result: AutoResetUi) -> UNNotificationRequest? {
        let expiry = expiry(result)
        let failure = String(localized: "Headroom could not use your \(result.accountName) spare reset")
        switch result.outcome {
        case "success":
            let back = result.givenBack.filter { $0.percent >= 1 }.map { "\(Words.percent($0.percent)) of \($0.label)" }
            return request(
                result, title: String(localized: "Used your \(result.accountName) spare reset before it expired"),
                body: back.isEmpty
                    ? String(localized: "It would have been lost at \(expiry).")
                    : String(localized: "You got back \(back.formatted(.list(type: .and))).")
            )
        case "nothingToReset", "noCredit":
            return nil
        case "unconfirmed":
            return request(
                result, title: String(localized: "Your \(result.accountName) spare reset may have been used"),
                body: result.isTriedAgain
                    ? String(localized: "The answer got lost on the way. Headroom keeps asking until shortly before \(expiry).")
                    : String(localized: "The answer got lost on the way, so Headroom does not try again. The next sync shows if it worked.")
            )
        case "blocked":
            return request(result, title: failure, body: String(
                localized: "An earlier spare reset was never confirmed. Open Headroom to settle it before this one expires at \(expiry)."
            ))
        case "signInAgain":
            return request(
                result, title: String(localized: "Sign in again to keep your \(result.accountName) spare reset"),
                body: String(localized: "It expires at \(expiry), and nothing can use it until you sign in.")
            )
        case "ineligible", "unsupported":
            return request(result, title: failure, body: String(localized: "\(result.accountName) says that it can no longer be used."))
        case "busy":
            return request(
                result, title: String(localized: "Your \(result.accountName) spare reset is about to expire"),
                body: String(localized: "It expires at \(expiry). You have it open in Headroom, so it is yours to use.")
            )
        default:
            return request(result, title: failure, body: result.isTriedAgain
                ? String(localized: "It expires at \(expiry). Headroom keeps trying until shortly before.")
                : String(localized: "It expires at \(expiry). Open Headroom to use it yourself."))
        }
    }

    /// This Mac was away for so long that the hub has deleted some of its messages.
    static var olderNewsIsGone: UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = String(localized: "Some messages of your hub are gone")
        content.body = String(localized: "This Mac was away for a long time. Your hub may have used spare resets that you did not hear about.")
        return request("hubNews:gone", content)
    }

    /// It expired while Headroom was still trying.
    static func lost(_ result: AutoResetUi) -> UNNotificationRequest {
        if result.outcome == "unconfirmed" {
            return request(
                result, title: String(localized: "Your \(result.accountName) spare reset may have been used"),
                body: String(localized: "The answer never came before it expired at \(expiry(result)). Your usage shows if it worked.")
            )
        }
        return request(result, title: String(localized: "Your \(result.accountName) spare reset expired"),
                body: String(localized: "Headroom tried to use it, but it did not work before \(expiry(result))."))
    }

    private static func expiry(_ result: AutoResetUi) -> String {
        Words.time(Date(epochSeconds: result.expiresAtEpochSeconds))
    }

    /// The same id for all that is said about one reset, so the last word replaces the ones before.
    private static func request(_ result: AutoResetUi, title: String, body: String) -> UNNotificationRequest {
        let content = UNMutableNotificationContent()
        content.title = title
        content.body = body
        content.userInfo = ["accountId": result.accountId]
        return request("autoReset:\(result.key)", content)
    }

    private static func request(_ id: String, _ content: UNMutableNotificationContent) -> UNNotificationRequest {
        content.sound = .default
        content.threadIdentifier = "resets"
        return UNNotificationRequest(identifier: id, content: content, trigger: nil)
    }
}
