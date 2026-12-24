import Foundation

/// What Headroom does with resets on its own. Only the Mac app can: a phone does not let an app run
/// at a chosen minute.
enum ResetHabits {
    /// How many minutes before it expires a reset is used, or 0 to leave it to the user.
    static let useBeforeKey = "useExpiringResetsMinutes"
    /// Whether a limit that runs out offers the reset that brings it back.
    static let offersKey = "offersResets"

    static let choices = [60, 30, 15, 5]

    static func register(in defaults: UserDefaults = .standard) {
        defaults.register(defaults: [offersKey: true])
    }

    /// Only a time that can be chosen counts: using a reset cannot be undone.
    static func minutes(in defaults: UserDefaults = .standard) -> Int {
        let minutes = defaults.integer(forKey: useBeforeKey)
        return choices.contains(minutes) ? minutes : 0
    }

    static func offers(in defaults: UserDefaults = .standard) -> Bool { defaults.bool(forKey: offersKey) }
}
