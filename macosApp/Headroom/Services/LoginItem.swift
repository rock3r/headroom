import Observation
import ServiceManagement

/// Whether Headroom opens when the user logs in. macOS keeps the answer, and the user can change it
/// in System Settings, so this reads it again rather than remembering it.
@MainActor
@Observable
final class LoginItem {
    enum Status: Equatable {
        case off
        case on
        /// The user must allow it in System Settings first.
        case needsApproval
    }

    private(set) var status: Status = .off
    private(set) var failed = false

    init() {
        update()
    }

    func update() {
        status = switch SMAppService.mainApp.status {
        case .enabled: .on
        case .requiresApproval: .needsApproval
        default: .off
        }
    }

    func set(_ enabled: Bool) {
        failed = false
        do {
            if enabled {
                try SMAppService.mainApp.register()
            } else {
                try SMAppService.mainApp.unregister()
            }
        } catch {
            // Waiting for approval is reported as an error too, and has its own message.
            failed = SMAppService.mainApp.status != .requiresApproval
        }
        update()
    }

    func openSystemSettings() {
        SMAppService.openSystemSettingsLoginItems()
    }
}
