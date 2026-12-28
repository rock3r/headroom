import Foundation
import HeadroomKit
import UserNotifications

/// Looks after the resets while the panel is closed: uses one that is about to expire, when the user
/// wants that, and offers one when a limit runs out. HeadroomKit decides which, and makes sure that
/// no reset is used twice.
@MainActor
final class ResetKeeper {
    private let model: AppModel
    private let center = UNUserNotificationCenter.current()
    private let defaults: UserDefaults
    private var isRunning = false
    private var tries = ResetTries()
    /// The resets that the current run said something about.
    private var keys: Set<String> = []
    /// Keeps macOS from slowing the app down while a reset is close to its end.
    private var activity: (any NSObjectProtocol)?

    init(model: AppModel, defaults: UserDefaults = .standard) {
        self.model = model
        self.defaults = defaults
        ResetHabits.register(in: defaults)
        model.handledResets = { defaults.stringArray(forKey: Keys.handled) ?? [] }
        model.automaticResets = defaults.dictionary(forKey: Keys.used) as? [String: Date] ?? [:]
    }

    /// Runs at every change of the overview, which comes at least once a minute.
    func start() {
        follow { [weak self] in self?.look() }
    }

    private func look() {
        guard let overview = model.overview, !overview.isDemo, !model.isHub else {
            stayAwake(false)
            return
        }
        let minutes = ResetHabits.minutes(in: defaults)
        stayAwake(minutes > 0 && Self.expiresWithinADay(overview))
        guard minutes > 0, !isRunning else { return }
        isRunning = true
        Task {
            await useExpiring()
            isRunning = false
        }
    }

    private func useExpiring() async {
        let handled = defaults.stringArray(forKey: Keys.handled) ?? []
        // Read again right before a reset is used: the user may have turned this off meanwhile.
        let lead = { @Sendable in KotlinInt(int: Int32(ResetHabits.minutes())) }
        keys = []
        let left = try? await model.headroom.resets.automatic.useExpiring(leadMinutes: lead, handled: handled) { [weak self] result in
            MainActor.assumeIsolated { self?.took(result) }
        }
        if let left { defaults.set(left, forKey: Keys.handled) }
        tries.keep(keys)
        for result in tries.lost() { say(ResetNotices.lost(result), about: result.accountId) }
    }

    /// Saved at once: if Headroom quits now, the next run must know what this one did.
    private func took(_ result: AutoResetUi) {
        keys.insert(result.key)
        if !result.isTriedAgain {
            defaults.set((defaults.stringArray(forKey: Keys.handled) ?? []) + [result.key], forKey: Keys.handled)
        }
        if result.outcome == "success" {
            model.resetWorked(accountId: result.accountId)
            model.automaticResets[result.accountId] = .now
            model.automaticFailures[result.accountId] = nil
            defaults.set(model.automaticResets, forKey: Keys.used)
        }
        guard let notice = tries.notice(for: result) else { return }
        say(notice, about: result.outcome == "success" ? nil : result.accountId)
    }

    /// The panel shows a failure too, as notifications may be off.
    private func say(_ notice: UNNotificationRequest, about accountId: String?) {
        if let accountId { model.automaticFailures[accountId] = notice.content.title }
        Task { try? await center.add(notice) }
    }

    private static func expiresWithinADay(_ overview: OverviewUi) -> Bool {
        overview.accounts.contains { account in
            account.resets?.pools.contains { pool in
                guard pool.canUseNow, let expiry = pool.soonestExpiryEpochSeconds?.int64Value else { return false }
                return expiry - overview.nowEpochSeconds < 24 * 3600
            } ?? false
        }
    }

    private func stayAwake(_ needed: Bool) {
        if needed, activity == nil {
            activity = ProcessInfo.processInfo.beginActivity(
                options: .userInitiatedAllowingIdleSystemSleep, reason: "A reset is about to expire"
            )
        } else if !needed, let activity {
            ProcessInfo.processInfo.endActivity(activity)
            self.activity = nil
        }
    }

    /// Makes the offers that are due and takes back the ones that no longer hold. It runs after the
    /// other notifications are planned, since that sets the categories anew.
    func updateOffers() async {
        let offered = defaults.stringArray(forKey: Keys.offered) ?? []
        guard ResetHabits.offers(in: defaults) else {
            center.removeDeliveredNotifications(withIdentifiers: offered)
            defaults.removeObject(forKey: Keys.offered)
            return
        }
        guard let plan = try? await model.headroom.notifications.resetOffers(offered: offered) else { return }
        center.setNotificationCategories(await center.notificationCategories().union([ResetNotices.category]))
        center.removeDeliveredNotifications(withIdentifiers: plan.cancel)
        var out = plan.offered
        let status = await center.notificationSettings().authorizationStatus
        for offer in plan.post {
            // One that macOS did not take is made again next time.
            let isAllowed = status == .authorized || status == .provisional
            if isAllowed, (try? await center.add(ResetNotices.offer(offer))) != nil { continue }
            out.removeAll { $0 == offer.id }
        }
        if out != offered { defaults.set(out, forKey: Keys.offered) }
    }

    private enum Keys {
        static let handled = "resets.handled"
        static let used = "resets.used"
        static let offered = "resets.offered"
    }
}
