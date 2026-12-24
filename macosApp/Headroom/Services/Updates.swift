import Foundation
import Observation

/// Looks for new versions of Headroom and installs them.
@MainActor
protocol Updater: AnyObject {
    var onEvent: (UpdateEvent) -> Void { get set }
    var lastChecked: Date? { get }
    var checksByItself: Bool { get set }
    var installsByItself: Bool { get set }
    /// The user asked: looks now, and shows what it finds.
    func check()
}

enum UpdateEvent {
    /// Found while the user was doing something else, so nothing is on screen yet.
    case found(version: String)
    /// The user saw the new version.
    case seen
    case checked
}

/// What the panel and Settings show about new versions of Headroom.
@MainActor
@Observable
final class Updates {
    /// The new version that waits for the user.
    private(set) var waiting: String?
    private(set) var lastChecked: Date?

    var checksByItself: Bool {
        didSet { updater.checksByItself = checksByItself }
    }

    var installsByItself: Bool {
        didSet { updater.installsByItself = installsByItself }
    }

    @ObservationIgnored private let updater: any Updater

    init(updater: any Updater) {
        self.updater = updater
        lastChecked = updater.lastChecked
        checksByItself = updater.checksByItself
        installsByItself = updater.installsByItself
        updater.onEvent = { [weak self] in self?.follow($0) }
    }

    func check() { updater.check() }

    private func follow(_ event: UpdateEvent) {
        switch event {
        case let .found(version): waiting = version
        case .seen: waiting = nil
        case .checked: lastChecked = updater.lastChecked
        }
    }

    /// The version of this app.
    static var current: String {
        Bundle.main.object(forInfoDictionaryKey: "CFBundleShortVersionString") as? String ?? ""
    }

    /// Only a build that knows the key of Headroom's updates can tell a real one from a forged one.
    static func canUpdate(publicKey: String?) -> Bool {
        publicKey?.isEmpty == false
    }

    /// Nil when this build does not update itself. A debug build never does: the update would
    /// replace what a developer just built.
    static func live() -> Updates? {
        #if DEBUG
        nil
        #else
        canUpdate(publicKey: Bundle.main.object(forInfoDictionaryKey: "SUPublicEDKey") as? String)
            ? Updates(updater: SparkleUpdater()) : nil
        #endif
    }
}
