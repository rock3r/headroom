import HeadroomKit

extension HubMoveUi {
    /// The app has asked, or is about to ask, the hub to take the accounts over.
    var isUnderway: Bool { step == .sending || step == .asking }

    /// The names of the waiting accounts that the hub has already, or that are new to it.
    static func names(_ accounts: [WaitingAccountUi], onHub: Bool) -> String {
        accounts.filter { $0.isOnHub == onHub }.map(\.name).formatted(.list(type: .and))
    }

    /// Which of the waiting accounts leave this device without going to the hub.
    static func left(_ accounts: [WaitingAccountUi], moving: Set<String>) -> [String] {
        accounts.filter { !moving.contains($0.id) }.map(\.name)
    }
}
