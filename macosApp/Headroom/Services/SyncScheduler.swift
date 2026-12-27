import AppKit
import HeadroomKit
import Network

/// Keeps the numbers fresh while the panel is closed: as often as the user chose, right after a
/// reset, and when the Mac wakes or is online again. With "Only when I open Headroom" it does
/// nothing. A hub syncs by itself, so with one this only connects again after a sleep.
@MainActor
final class SyncScheduler {
    private let model: AppModel
    private var timer: Timer?
    private var lastAttempt: Date?
    private var awaited: Date?
    private var retry: Date?
    private var isSyncing = false
    private let network = NWPathMonitor()
    private var wasOffline = false
    private var observer: NSObjectProtocol?

    init(model: AppModel) {
        self.model = model
    }

    func start() {
        follow { [weak self] in self?.plan() }
        observer = NSWorkspace.shared.notificationCenter.addObserver(
            forName: NSWorkspace.didWakeNotification, object: nil, queue: .main
        ) { [weak self] _ in
            MainActor.assumeIsolated { self?.syncIfStale(after: SyncPolicy.wakeDelay) }
        }
        network.pathUpdateHandler = { [weak self] path in
            let online = path.status == .satisfied
            Task { @MainActor in self?.networkChanged(online: online) }
        }
        network.start(queue: .main)
    }

    private var minutes: Int? { model.settings?.syncMinutes?.intValue }

    /// When the newest numbers came in.
    private var updated: Date? {
        model.accounts.compactMap { $0.updatedAtEpochSeconds?.int64Value }.max().map(Date.init(epochSeconds:))
    }

    /// Sets the timer for the next sync. It runs again whenever the state it reads changes.
    private func plan() {
        let upcoming = (model.horizon?.events ?? []).map { Date(epochSeconds: $0.atEpochSeconds) }
        // A failed sync counts here too, or it would be repeated without a pause.
        let last = [updated, lastAttempt].compactMap(\.self).max()
        let minutes = self.minutes
        timer?.invalidate()
        timer = nil
        guard model.overview != nil, !model.isDemo, !model.isHub else { return }
        let now = Date.now
        awaited = SyncPolicy.awaited(current: awaited, upcoming: upcoming, now: now)
        guard let next = SyncPolicy.nextSync(last: last, minutes: minutes, reset: awaited, retry: retry, now: now) else { return }
        let isRetry = retry.map { $0 <= next } ?? false
        let timer = Timer(fire: next, interval: 0, repeats: false) { [weak self] _ in
            MainActor.assumeIsolated { self?.sync(isRetry: isRetry) }
        }
        timer.tolerance = SyncPolicy.tolerance(until: next, now: now)
        RunLoop.main.add(timer, forMode: .common)
        self.timer = timer
    }

    /// One at a time: a Mac that wakes has a timer that is late, a new network and the wake itself.
    private func sync(isRetry: Bool = false) {
        guard !isSyncing else { return }
        isSyncing = true
        let before = updated
        lastAttempt = .now
        awaited = nil
        retry = nil
        Task { [weak self, model] in
            await model.refreshAll()
            guard let self else { return }
            isSyncing = false
            if updated == before, !isRetry { retry = .now.addingTimeInterval(SyncPolicy.retryDelay) }
            plan()
        }
    }

    private func syncIfStale(after delay: Duration) {
        guard !model.isHub else {
            Task { [model] in
                try? await Task.sleep(for: delay)
                model.headroom.hub.wake()
            }
            return
        }
        guard minutes != nil, !model.isDemo else { return }
        Task { [weak self] in
            try? await Task.sleep(for: delay)
            // The age of the numbers counts, not the last attempt: that one may have failed.
            guard let self, SyncPolicy.shouldRefreshOnOpen(updatedAt: updated, now: .now) else { return }
            sync()
        }
    }

    private func networkChanged(online: Bool) {
        if online, wasOffline { syncIfStale(after: SyncPolicy.networkDelay) }
        wasOffline = !online
    }
}
