import HeadroomKit

extension HubMoveUi {
    /// The app has asked, or is about to ask, the hub to take the accounts over.
    var isUnderway: Bool { step == .sending || step == .asking }

    /// Which of the waiting accounts leave this device without going to the hub.
    static func left(_ accounts: [WaitingAccountUi], moving: Set<String>) -> [String] {
        accounts.filter { !moving.contains($0.id) }.map(\.name)
    }
}
