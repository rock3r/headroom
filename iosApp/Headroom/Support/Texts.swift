import HeadroomKit
import SwiftUI

/// The text for HeadroomKit's ids, worded as in the Android app. They are `LocalizedStringKey`s, so
/// the String Catalog picks them up.
enum Texts {
    /// Why an account's last sync failed.
    static func syncError(_ id: String) -> LocalizedStringKey {
        switch id {
        case "auth": "Sign-in expired. Sign in again to update."
        case "access": "This plan has no usage data."
        case "rateLimited": "The provider asked Headroom to slow down. Showing the last numbers."
        case "network": "No connection. Showing the last numbers."
        case "parse": "Headroom could not read the provider's answer. Showing the last numbers."
        default: "Could not update. Showing the last numbers."
        }
    }

    /// Why a sign-in stopped.
    static func signInError(_ id: String) -> LocalizedStringKey {
        switch id {
        case "denied": "The sign-in was declined on the provider's page."
        case "expired": "The sign-in took too long and expired."
        case "network": "There was no connection. Check it and try again."
        case "differentAccount": "You signed in to a different account. Sign in as the same account to update this one."
        case "hub": "Your hub did not answer. Check that it is running and try again."
        case "hubNetwork": "Your hub could not reach the provider. Check the connection of your hub and try again."
        case "unsafePage": "Your hub sent a page that does not belong to the provider. Headroom did not open it."
        case "notSaved": "Your hub could not save the account. Check the disk of its computer, then try again."
        case "notRead": "You are signed in, but your hub has not sent the new limits yet. Try again."
        default: "Something went wrong. Try again."
        }
    }

    static func pace(_ id: String) -> LocalizedStringKey {
        switch id {
        case "over": "Over pace"
        case "under": "Under pace"
        default: "On pace"
        }
    }

    static func windowKind(_ id: String) -> LocalizedStringKey {
        switch id {
        case "session": "Session"
        case "daily": "Daily"
        case "weekly": "Weekly"
        case "monthly": "Monthly"
        case "credit": "Credit"
        default: "Limit"
        }
    }

    /// What the big number on a card measures: "weekly used", "session left".
    static func quotaLabel(_ kind: String, left: Bool) -> LocalizedStringKey {
        switch (kind, left) {
        case ("weekly", false): "weekly used"
        case ("monthly", false): "monthly used"
        case ("daily", false): "daily used"
        case ("session", false): "session used"
        case ("credit", false): "credit used"
        case (_, false): "used"
        case ("weekly", true): "weekly left"
        case ("monthly", true): "monthly left"
        case ("daily", true): "daily left"
        case ("session", true): "session left"
        case ("credit", true): "credit left"
        case (_, true): "left"
        }
    }

    /// "62% used" or "38% left".
    static func percent(_ window: WindowUi, left: Bool) -> String {
        left
            ? String(localized: "\(Int(window.leftPercent.rounded()))% left")
            : String(localized: "\(Int(window.usedPercent.rounded()))% used")
    }

    static func windowKindResource(_ id: String) -> LocalizedStringResource {
        switch id {
        case "session": "Session"
        case "daily": "Daily"
        case "weekly": "Weekly"
        case "monthly": "Monthly"
        case "credit": "Credit"
        default: "Limit"
        }
    }

    /// What a provider calls its console where API keys are created.
    static func apiKeyConsoleName(providerId: String?, providerName: String) -> String {
        switch providerId {
        case "opencode-go": String(localized: "the OpenCode Console")
        case "zai": String(localized: "the Z.AI console")
        default: providerName
        }
    }

    /// The short provider name used in inline API key errors.
    static func apiKeyShortProviderName(providerId: String?, providerName: String) -> String {
        providerId == "opencode-go" ? "OpenCode" : providerName
    }

    static func apiKeyExpiredBody(providerId: String?, providerName: String) -> String {
        let console = apiKeyConsoleName(providerId: providerId, providerName: providerName)
        return String(localized: "This API key has expired. Create a new key in \(console), then replace it here.")
    }

    static func apiKeyRejection(providerId: String, providerName: String, rejection: String?) -> String {
        switch rejection {
        case "expired":
            let short = apiKeyShortProviderName(providerId: providerId, providerName: providerName)
            let console = apiKeyConsoleName(providerId: providerId, providerName: providerName)
            return String(localized: "\(short) says this key has expired. Create a new one in \(console).")
        case "unauthorized":
            return String(localized: "\(providerName) rejected this API key. Check that you copied all of it.")
        case "noQuota":
            return String(localized: "\(providerName) accepts this key, but gives no limits for it. Use a key of a plan that has limits.")
        default:
            return String(localized: "This key does not look right. Check that you copied all of it.")
        }
    }
}
