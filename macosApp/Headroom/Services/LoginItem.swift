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

    /// The list macOS keeps.
    @MainActor
    struct Service {
        let status: () -> Status
        let set: (Bool) throws -> Void
        let openSettings: () -> Void

        static let system = Service(
            status: {
                switch SMAppService.mainApp.status {
                case .enabled: .on
                case .requiresApproval: .needsApproval
                default: .off
                }
            },
            set: { try $0 ? SMAppService.mainApp.register() : SMAppService.mainApp.unregister() },
            openSettings: { SMAppService.openSystemSettingsLoginItems() }
        )
    }

    private let service: Service
    private(set) var status: Status = .off
    private(set) var failed = false

    init(service: Service = .system) {
        self.service = service
        update()
    }

    func update() {
        status = service.status()
    }

    func set(_ enabled: Bool) {
        failed = false
        do {
            try service.set(enabled)
        } catch {
            // Waiting for approval is reported as an error too, and has its own message.
            failed = service.status() != .needsApproval
        }
        update()
    }

    func openSystemSettings() {
        service.openSettings()
    }
}
