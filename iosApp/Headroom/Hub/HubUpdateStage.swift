import Foundation
import HeadroomKit

/// Where the hub is with its own update, as the hub page shows it.
enum HubUpdateStage: Equatable {
    /// Nothing newer that this app knows of.
    case none
    case ready(String)
    case running(String?, Step)
    /// The version it was about, and what the hub says about it.
    case failed(String?, String?)

    enum Step { case downloading, waiting, restarting, other }

    init(_ state: HubStateConnected) {
        guard let update = state.update else { self = .none; return }
        switch update.state {
        case .idle: self = update.targetVersion.map(Self.ready) ?? .none
        case .failed: self = .failed(update.targetVersion, update.message)
        case .downloading: self = .running(update.targetVersion, .downloading)
        case .waiting: self = .running(update.targetVersion, .waiting)
        case .restarting: self = .running(update.targetVersion, .restarting)
        // A newer hub can have steps that this Headroom does not know.
        default: self = .running(update.targetVersion, .other)
        }
    }

    var isRunning: Bool { if case .running = self { true } else { false } }

    /// The version that the user can have now.
    var offered: String? {
        switch self {
        case let .ready(version): version
        case let .failed(version, _): version
        case .none, .running: nil
        }
    }

    /// What the hub does now.
    var progress: String {
        guard case let .running(version, step) = self else { return "" }
        let name = version ?? String(localized: "the new version")
        return switch step {
        case .downloading: String(localized: "Your hub downloads \(name)")
        case .waiting: String(localized: "Your hub finishes its work first")
        case .restarting: String(localized: "Your hub starts \(name)")
        case .other: String(localized: "Your hub installs \(name)")
        }
    }
}

extension HubStateConnected {
    /// The hub is silent while it restarts, and that is no trouble. Everything else still is.
    var isBusyUpdating: Bool {
        HubUpdateStage(self).isRunning && [.fine, .unknown, .unreachable, .hubtooold].contains(health)
    }
}
