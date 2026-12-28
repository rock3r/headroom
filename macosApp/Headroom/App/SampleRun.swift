#if DEBUG
import Foundation
import HeadroomKit

/// The UI tests run the real app. With this in its environment it starts with no accounts, in a
/// folder of its own, and never opens the user's database or Keychain.
enum SampleRun {
    static let isOn = ProcessInfo.processInfo.environment["HEADROOM_SAMPLE_RUN"] != nil

    static func folder() -> URL {
        FileManager.default.temporaryDirectory.appending(path: "sample-run-\(UUID().uuidString)", directoryHint: .isDirectory)
    }
}

/// Sign-ins that are gone when the app quits.
final class ForgetfulStore: NSObject, SecureValueStore, @unchecked Sendable {
    private let lock = NSLock()
    private var values: [String: String] = [:]

    func read(key: String) -> String? { lock.withLock { values[key] } }

    func isUnreadable(key _: String) -> Bool { false }

    func write(key: String, value: String) -> Bool {
        lock.withLock { values[key] = value }
        return true
    }

    func delete(key: String) -> Bool {
        lock.withLock { values[key] = nil }
        return true
    }
}
#endif
