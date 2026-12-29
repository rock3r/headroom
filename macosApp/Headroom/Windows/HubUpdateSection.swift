import HeadroomKit
import SwiftUI

/// Where the hub is with its own update, as this page shows it.
enum HubUpdateStage: Equatable {
    /// Nothing newer that this Mac knows of.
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

/// Offers a new version of the hub, and shows how its update goes.
struct HubUpdateSection: View {
    let state: HubStateConnected
    /// Off when another button on the page does the same.
    var offersRetry = true
    let onUpdate: () -> Void

    var body: some View {
        switch HubUpdateStage(state) {
        case .none: EmptyView()
        case let .ready(version):
            Section {
                row("Version \(version) is ready", button: "Update Hub")
            } footer: {
                note("The hub does not answer for about a minute. If the new version does not start, the hub goes back to \(state.version).")
            }
        case .running:
            Section {
                WaitingLine(text: "\(HubUpdateStage(state).progress)")
            } footer: {
                note("Headroom shows the last numbers until the hub is back.")
            }
        case let .failed(version, message):
            Section {
                VStack(alignment: .leading, spacing: 5) {
                    Label("The update did not work", systemImage: "exclamationmark.triangle.fill").foregroundStyle(.alarmInk)
                    if let message { Text(verbatim: message).foregroundStyle(.quietInk).textSelection(.enabled) }
                }
                .fixedSize(horizontal: false, vertical: true)
                if offersRetry, let version { row("Version \(version)", button: "Try Again") }
            }
        }
    }

    private func row(_ title: LocalizedStringKey, button: LocalizedStringKey) -> some View {
        LabeledContent(title) { Button(button, action: onUpdate) }
    }

    private func note(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.callout)
            .foregroundStyle(.quietInk)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
    }
}
