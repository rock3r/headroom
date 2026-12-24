import Foundation
import Sparkle

/// Updates Headroom from its GitHub releases, with Sparkle. `Info.plist` has the address of the feed
/// and the key that every update must be signed with.
@MainActor
final class SparkleUpdater: NSObject, Updater {
    var onEvent: (UpdateEvent) -> Void = { _ in }
    private var controller: SPUStandardUpdaterController!
    /// Installs a version that is already downloaded, and opens Headroom again.
    private var install: (() -> Void)?

    override init() {
        super.init()
        controller = SPUStandardUpdaterController(startingUpdater: true, updaterDelegate: self, userDriverDelegate: self)
    }

    var lastChecked: Date? { controller.updater.lastUpdateCheckDate }

    var checksByItself: Bool {
        get { controller.updater.automaticallyChecksForUpdates }
        set { controller.updater.automaticallyChecksForUpdates = newValue }
    }

    var installsByItself: Bool {
        get { controller.updater.automaticallyDownloadsUpdates }
        set { controller.updater.automaticallyDownloadsUpdates = newValue }
    }

    func check() {
        if let install {
            install()
        } else {
            controller.checkForUpdates(nil)
        }
    }
}

extension SparkleUpdater: SPUUpdaterDelegate {
    func updater(_: SPUUpdater, didFinishUpdateCycleFor _: SPUUpdateCheck, error _: (any Error)?) {
        onEvent(.checked)
    }

    /// Sparkle installs a version it downloaded by itself when the app quits, which a menu bar app
    /// hardly ever does. So the panel offers it too.
    func updater(
        _: SPUUpdater, willInstallUpdateOnQuit item: SUAppcastItem, immediateInstallationBlock install: @escaping () -> Void
    ) -> Bool {
        self.install = install
        onEvent(.found(version: item.displayVersionString))
        return true
    }
}

/// Sparkle's window would open behind other apps when Headroom finds a version by itself. The panel
/// then says so instead, and the window opens when the user asks for it.
///
/// Sparkle calls these on the main thread, but its header does not say so.
extension SparkleUpdater: @preconcurrency SPUStandardUserDriverDelegate {
    var supportsGentleScheduledUpdateReminders: Bool { true }

    func standardUserDriverShouldHandleShowingScheduledUpdate(_: SUAppcastItem, andInImmediateFocus immediateFocus: Bool) -> Bool {
        immediateFocus
    }

    func standardUserDriverWillHandleShowingUpdate(_ handles: Bool, forUpdate update: SUAppcastItem, state _: SPUUserUpdateState) {
        if !handles { onEvent(.found(version: update.displayVersionString)) }
    }

    func standardUserDriverDidReceiveUserAttention(forUpdate _: SUAppcastItem) {
        onEvent(.seen)
    }
}
