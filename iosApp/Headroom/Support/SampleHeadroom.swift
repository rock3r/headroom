#if DEBUG
import Foundation
import HeadroomKit

/// UI tests and screenshots look at a hub that is not there: `-hubMoment connected-fine`.
@MainActor
enum SampleHeadroom {
    static var hubMoment: String? {
        let arguments = ProcessInfo.processInfo.arguments
        guard let index = arguments.firstIndex(of: "-hubMoment"), index + 1 < arguments.count else { return nil }
        return arguments[index + 1]
    }

    static func model(hubMoment: String) -> AppModel {
        let directory = FileManager.default.temporaryDirectory
            .appending(path: "headroom-sample-\(UUID().uuidString)", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        return AppModel(headroom: OpenSampleHeadroomKt.openSampleHeadroom(
            directory: directory.path(percentEncoded: false), secrets: SampleSecrets(), hubMoment: hubMoment
        ))
    }
}

/// Made-up sign-ins, which are gone when the app closes.
private final class SampleSecrets: NSObject, SecureValueStore, @unchecked Sendable {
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
