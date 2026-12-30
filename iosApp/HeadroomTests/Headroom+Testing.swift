import HeadroomKit

extension Headroom {
    /// A real Headroom in a directory of the test's own, which it removes in the end.
    static func testing(directory: String, secrets: any SecureValueStore) -> Headroom {
        OpenHeadroomKt.openHeadroom(directory: directory, deviceDirectory: directory, secrets: secrets, onNewIds: { _ in })
    }
}
