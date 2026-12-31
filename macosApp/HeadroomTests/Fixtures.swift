import Foundation
import HeadroomKit
@testable import HeadroomApp

/// A limit in few words. Times are hours from now.
struct Limit {
    var id = "weekly"
    var label = "Weekly"
    var kind = "weekly"
    var used = 40.0
    var resetsIn: Double? = 60
    var pace: Double?
    var urgent = false
    var unlimited = false
    var alertOn = false
}

/// Made-up states of the app, for the tests and the state renderer.
@MainActor
enum Fixtures {
    static let now = Date.now

    /// An account on a hub that this Headroom is too old for.
    static let stranger = UnknownAccountUi(id: "new", providerName: "Tomorrow AI", name: "ada@example.com")

    /// The same accounts on a hub.
    static func onHub(_ accounts: [AccountUi], health: HubHealth = .fine, hasState: Bool = true, canSignIn: Bool = true, unknown: [UnknownAccountUi] = [], useResets: Int32 = 0, unchecked: Set<String> = [], state: HubStateConnected? = nil) -> AppModel {
        let model = model(accounts)
        model.hubState = state ?? HubStateConnected(address: "192.168.1.20:8750", version: "1.8.0", health: health, checkedAt: nil, isChecking: false, notice: nil, update: nil, outside: nil, publicName: nil)
        model.hubLive = HubLiveUi(isLive: health == .fine, hasState: hasState, canSignIn: canSignIn, canChangeSettings: true, useResetsMinutes: useResets, hubId: "hub", lastNotice: 0, unknownAccounts: unknown, uncheckedAccounts: unchecked)
        return model
    }

    /// A hub that says this about its own update.
    static func hub(_ state: ProtocolHubUpdateState, to version: String? = "1.9.0", message: String? = nil, health: HubHealth = .fine) -> HubStateConnected {
        HubStateConnected(address: "192.168.1.20:8750", version: "1.8.0", health: health, checkedAt: KotlinLong(value: Int64(Date.now.timeIntervalSince1970)),
                          isChecking: false, notice: nil, update: ProtocolHubUpdate(state: state, targetVersion: version, message: message), outside: nil, publicName: nil)
    }

    static let waiting = waiting(onHub: [])

    /// - Parameter onHub: the accounts that the hub has already.
    static func waiting(onHub: Set<String>) -> [WaitingAccountUi] {
        [("claude", "Claude"), ("codex", "Work"), ("zai", "a-very-long-name-for-an-account@example.com")].map { id, name in
            WaitingAccountUi(id: id, providerId: id, name: name, isOnHub: onHub.contains(id))
        }
    }

    /// Where a move of the accounts to the hub is.
    static func move(
        _ step: HubMoveStep = .none, problem: HubMoveProblem? = nil, account: String? = nil,
        waiting: [WaitingAccountUi] = waiting, moved: [MovedAccountUi] = [], lost: [String] = []
    ) -> HubMoveUi {
        HubMoveUi(step: step, canStart: step == .none && !waiting.isEmpty, waiting: waiting, problem: problem,
                  problemAccount: account, moved: moved, lostProviders: lost,
                  moving: step == .none ? [] : Fixtures.waiting.map { MovingAccountUi(providerId: $0.providerId, name: $0.name) })
    }

    static func moved(_ name: String, provider: String = "claude", wasOnHub: Bool = false, isUnsure: Bool = false, keptLinks: [String] = []) -> MovedAccountUi {
        MovedAccountUi(providerId: provider, name: name, hubId: "hub-\(name)", wasOnHub: wasOnHub, isUnsure: isUnsure, keptLinks: keptLinks)
    }

    static func model(
        _ accounts: [AccountUi], outlook: OutlookUi? = nil, outages: [OutageUi] = [], isDemo: Bool = false, display: String = "left", now: Date = now
    ) -> AppModel {
        let directory = FileManager.default.temporaryDirectory.appending(path: "headroom-\(UUID().uuidString)", directoryHint: .isDirectory)
        try? FileManager.default.createDirectory(at: directory, withIntermediateDirectories: true)
        let headroom = OpenHeadroomKt.openMacHeadroom(directory: directory.path(percentEncoded: false), secrets: ForgetfulStore())
        let model = AppModel(headroom: headroom, live: false)
        model.hubState = HubStateNotConnected(notice: nil, address: nil)
        let events = events(accounts, now: now)
        // The account that is running out does so whatever its numbers are.
        let runningOut = outlook.flatMap { $0.kind == "runningOut" ? $0 : nil }
        let next = events.first
        model.overview = OverviewUi(
            accounts: accounts, isDemo: isDemo,
            nextReset: next.map {
                NextResetUi(accountId: $0.accountId, accountTitle: $0.accountTitle, providerName: $0.accountTitle,
                            windowLabel: $0.windowLabels.first ?? "", resetsAtEpochSeconds: $0.atEpochSeconds,
                            windowId: "weekly", kind: "weekly", alertOn: false)
            },
            display: display, sort: "yourOrder", nextResetTile: nil, tightestTile: nil,
            yourOrder: accounts.map(\.id), nowEpochSeconds: Int64(now.timeIntervalSince1970)
        )
        model.horizon = HorizonUi(
            nowEpochSeconds: Int64(now.timeIntervalSince1970),
            endEpochSeconds: Int64(now.addingTimeInterval(7 * 86_400).timeIntervalSince1970),
            outlook: outlook ?? Self.outlook(of: accounts, now: now), events: events,
            windows: accounts.flatMap { account in
                account.windows.map { window in
                    let end = window.id == account.primary?.id && account.id == runningOut?.accountId ? runningOut?.atEpochSeconds : nil
                    return ProjectedWindowUi(
                        accountId: account.id, windowId: window.id, usedPercent: window.usedPercent, lastResetEpochSeconds: nil,
                        needsAttention: window.needsAttention, isInTrouble: end != nil || window.isOut, runsOutAtEpochSeconds: end,
                        expectedPercent: window.expectedPercent, nextResetEpochSeconds: window.resetsAtEpochSeconds
                    )
                }
            },
            outages: outages
        )
        model.settings = settings(display: display)
        // A stand-in for HeadroomKit's forecast: everything is empty once its reset is past, and
        // twice as full before.
        model.project = { date in
            let at = Int64(date.timeIntervalSince1970)
            let windows = accounts.flatMap { account in
                account.windows.map { window in
                    let reset = window.resetsAtEpochSeconds.flatMap { $0.int64Value <= at ? KotlinLong(longLong: $0.int64Value) : nil }
                    let used = reset != nil ? 6 : min(window.usedPercent * 1.35, 100)
                    return ProjectedWindowUi(accountId: account.id, windowId: window.id, usedPercent: used, lastResetEpochSeconds: reset,
                                             needsAttention: used >= 90 || reset == nil && window.needsAttention, isInTrouble: used >= 100,
                                             runsOutAtEpochSeconds: nil, expectedPercent: nil, nextResetEpochSeconds: reset == nil ? window.resetsAtEpochSeconds : nil)
                }
            }
            let main = accounts.compactMap { account in
                windows.first { $0.accountId == account.id && $0.windowId == account.primary?.id }.map { (account, $0.usedPercent) }
            }
            return ProjectionUi(atEpochSeconds: at, outlook: Self.outlook(main), windows: windows)
        }
        return model
    }

    static func settings(display: String = "left") -> SettingsUi {
        SettingsUi(quotaDisplay: display, syncFrequency: "minutes15", syncMinutes: 15, theme: "system", reduceMotion: false,
                   palette: "headroom", overviewSort: "yourOrder", refreshShimmer: true, resetConfetti: true,
                   resetIsland: false, resetExpiryReminders: true, keepLongHistory: false)
    }

    /// The outlook that fits the accounts, so the headline never contradicts the rows.
    static func outlook(of accounts: [AccountUi], now: Date = now) -> OutlookUi {
        let known = accounts.filter { !$0.signInExpired }
        return outlook(known.compactMap { account in account.primary.map { (account, $0.usedPercent) } })
    }

    private static func outlook(_ main: [(account: AccountUi, used: Double)]) -> OutlookUi {
        guard let tightest = main.max(by: { $0.used < $1.used }), tightest.used >= 90 else {
            return outlook("clear", tightest: main.map(\.used).max())
        }
        let reset = tightest.account.primary?.resetsAtEpochSeconds.map { (Double($0.int64Value) - now.timeIntervalSince1970) / 3600 }
        return outlook(tightest.used >= 100 ? "limitReached" : "tight", tightest.account, in: reset, tightest: tightest.used)
    }

    static func outlook(
        _ kind: String, _ account: AccountUi? = nil, in hours: Double? = nil, roomiest: AccountUi? = nil, tightest: Double? = nil, now: Date = now
    ) -> OutlookUi {
        OutlookUi(kind: kind, accountId: account?.id, accountTitle: account?.title,
                  atEpochSeconds: hours.map { epoch($0, now: now) },
                  roomiestAccountId: roomiest?.id, roomiestAccountTitle: roomiest?.title,
                  roomiestLeftPercent: roomiest?.primary.map { KotlinDouble(double: $0.leftPercent) },
                  tightestUsedPercent: tightest.map { KotlinDouble(double: $0) })
    }

    static func account(
        _ provider: String, title: String, plan: String? = nil, limits: [Limit], id: String? = nil, updated: Double = -2 / 60,
        signInExpired: Bool = false, error: String? = nil, resets: AccountResetsUi? = nil, balance: BalanceUi? = nil,
        refreshing: Bool = false, cursor: String? = nil, sharesCursor: Bool = false, now: Date = now
    ) -> AccountUi {
        let windows = limits.map { window($0, now: now) }
        return AccountUi(
            id: id ?? "\(provider)-\(title)", providerId: provider, providerName: title, title: title, label: "ada@example.com", plan: plan,
            primary: windows.first, windows: windows, isRefreshing: refreshing, signInExpired: signInExpired, error: error,
            updatedAtEpochSeconds: epoch(updated, now: now), needsAttention: windows.first?.needsAttention ?? false,
            resets: resets, balance: balance, separateAllowances: false, justReset: false,
            usesApiKey: false, authReason: nil, cursorPrompt: cursor,
            monthly: windows.dropFirst().first { $0.kind == "monthly" }, sharesCursorPool: sharesCursor
        )
    }

    static func provider(_ id: String) -> ProviderUi? { model([]).provider(id: id) }

    static func window(_ limit: Limit, now: Date = now) -> WindowUi {
        WindowUi(
            id: limit.id, label: limit.label, kind: limit.kind, usedPercent: limit.used, leftPercent: 100 - limit.used,
            resetsAtEpochSeconds: limit.resetsIn.map { epoch($0, now: now) }, expiresAtEpochSeconds: nil, pace: nil,
            expectedPercent: limit.pace.map { KotlinDouble(double: $0) }, needsAttention: limit.urgent,
            isInformational: false, isUnlimited: limit.unlimited, usedAmount: nil, limitAmount: nil, amountUnit: nil,
            canAlert: limit.kind != "session", alertOn: limit.alertOn, isRecognised: true, paceChip: nil, pacePoints: 0, parts: []
        )
    }

    static func session(_ used: Double, in hours: Double = 2.4) -> Limit {
        Limit(id: "session", label: "Session", kind: "session", used: used, resetsIn: hours)
    }

    static func resets(_ count: Int32, isUnclear: Bool = false, canSignIn: Bool = true) -> AccountResetsUi {
        let pool = ResetPoolUi(
            id: "codex", label: "Full reset", available: count, status: "available", scope: "codex",
            scopeWindows: ["Session", "Weekly"], soonestExpiryEpochSeconds: epoch(24 * 9, now: now), canUseNow: count > 0,
            total: nil, expiryLines: [ExpiryLineUi(kind: "at", atEpochSeconds: epoch(24 * 9, now: now), count: count)],
            isEarly: true, scopeWindowIds: ["session", "weekly"], clearsWindowIds: ["session", "weekly"], isOffered: true
        )
        return AccountResetsUi(availableNow: count, queued: 0, pools: [pool], canAskForMore: false, requiresSignIn: false,
                               canRedeem: true, ineligibleReason: nil, showsSummary: true, holdsNone: count == 0, notes: [], hasFooter: count > 0,
                               hasUnclearAttempt: isUnclear, canSignIn: canSignIn)
    }

    /// As Claude gave them out in December 2026: long names, and more than one in line.
    static func launchResets() -> AccountResetsUi {
        func pool(_ id: String, _ label: String, clears: String, in hours: Double, isNext: Bool = false) -> ResetPoolUi {
            ResetPoolUi(
                id: id, label: label, available: 1, status: isNext ? "ready" : "queued", scope: "windows", scopeWindows: [],
                soonestExpiryEpochSeconds: epoch(hours, now: now), canUseNow: isNext, total: 1,
                expiryLines: [ExpiryLineUi(kind: "at", atEpochSeconds: epoch(hours, now: now), count: 1)],
                isEarly: true, scopeWindowIds: [clears], clearsWindowIds: [], isOffered: isNext
            )
        }
        let pools = [
            pool("full", "One full limit reset (December 2026)", clears: "weekly_limits", in: 14, isNext: true),
            pool("fable", "New model launch: one Fable reset for Max, Team Premium and Enterprise Premium", clears: "weekly_scoped_fable", in: 1800),
            pool("fable-12", "New model launch: one more Fable reset at 12 months' tenure", clears: "weekly_scoped_fable", in: 1800),
            pool("fable-6", "New model launch: one more Fable reset at 6 months' tenure", clears: "weekly_scoped_fable", in: 1800),
        ]
        return AccountResetsUi(availableNow: 1, queued: 3, pools: pools, canAskForMore: false, requiresSignIn: false, canRedeem: true,
                               ineligibleReason: nil, showsSummary: true, holdsNone: false, notes: ["queued"], hasFooter: true, hasUnclearAttempt: false, canSignIn: true)
    }

    static func epoch(_ hours: Double, now: Date) -> KotlinLong {
        KotlinLong(longLong: Int64(now.addingTimeInterval(hours * 3600).timeIntervalSince1970))
    }

    static func epoch(_ hours: Double, now: Date) -> Int64 {
        Int64(now.addingTimeInterval(hours * 3600).timeIntervalSince1970)
    }

    /// The resets to come, with an account's limits that reset together as one.
    private static func events(_ accounts: [AccountUi], now: Date) -> [RailEventUi] {
        let start = Int64(now.timeIntervalSince1970)
        var events: [RailEventUi] = []
        for account in accounts where !account.signInExpired {
            let moments: Set<Int64> = Set(account.windows.compactMap { $0.resetsAtEpochSeconds?.int64Value })
            for at in moments where at > start {
                let windows = account.windows.filter { $0.resetsAtEpochSeconds?.int64Value == at }
                events.append(RailEventUi(
                    accountId: account.id, accountTitle: account.title, providerId: account.providerId,
                    atEpochSeconds: at, windowLabels: windows.map(\.label),
                    sessionOnly: windows.allSatisfy { $0.kind == "session" }
                ))
            }
        }
        return events.sorted { $0.atEpochSeconds < $1.atEpochSeconds }
    }

    // MARK: Ready-made states

    static func typical(now: Date = now) -> [AccountUi] {
        [
            account("claude", title: "Claude", plan: "Max 20x", limits: [
                Limit(used: 62, resetsIn: 91, pace: 46, alertOn: true), session(18),
                Limit(id: "opus", label: "Weekly Opus", used: 34, resetsIn: 91, alertOn: false),
            ], now: now),
            account("codex", title: "ChatGPT Codex", plan: "Pro", limits: [Limit(used: 21, resetsIn: 118, pace: 30), session(64, in: 0.8)],
                    resets: resets(2), now: now),
            account("copilot", title: "GitHub Copilot", plan: "Pro+", limits: [
                Limit(id: "monthly", label: "Premium requests", kind: "monthly", used: 74, resetsIn: 180, pace: 76),
            ], now: now),
            account("grok", title: "Grok", plan: "SuperGrok", limits: [Limit(used: 91, resetsIn: 20, pace: 88, urgent: true)], now: now),
        ]
    }

    struct Scene {
        let name: String
        let model: AppModel
        var configure: (PanelState) -> Void = { _ in }
    }

    /// Codex's row, open at a step of using a reset.
    private static func resetScene(_ name: String, _ step: any RedeemUi) -> Scene {
        let accounts = typical()
        let model = model(accounts)
        model.resetFlow.begin(accountId: accounts[1].id, askForMore: false)
        model.redeemStep = step
        return Scene(name: name, model: model, configure: { $0.show(accounts[1].id) })
    }

    /// A Z.AI account on a hub, at one step of the sign-in to ZCode that its resets need.
    private static func zCodeScene(_ name: String, _ step: any ServiceSignInUi) -> Scene {
        let zai = account("zai", title: "Z.AI", limits: [Limit(used: 55, resetsIn: 30)], resets: resets(0))
        let model = onHub([zai])
        model.resetFlow.begin(accountId: zai.id, askForMore: false)
        model.redeemStep = RedeemUiSignInRequired.shared
        model.zCodeStep = step
        return Scene(name: name, model: model, configure: { $0.show(zai.id) })
    }

    static func grok(_ title: String = "Grok", cursor: String?, signInExpired: Bool = false, sharesCursor: Bool = false) -> AccountUi {
        account("grok", title: title, plan: "SuperGrok", limits: [Limit(used: 61, resetsIn: 20, pace: 88)], signInExpired: signInExpired, cursor: cursor, sharesCursor: sharesCursor)
    }

    /// A Grok account that is not connected to Cursor, at one step of connecting it.
    static func connectingCursor(_ step: any ServiceSignInUi) -> AppModel {
        let grok = grok(cursor: "notLinked")
        let model = model([grok])
        model.cursorAccountId = grok.id
        model.cursorStep = step
        return model
    }

    static var scenes: [Scene] {
        let typical = typical()
        let longNames = [
            account("claude", title: "Claude · a-very-long-address.for-work@example-company.com", plan: "Enterprise Premium Seat", limits: [Limit(used: 100, resetsIn: 91, pace: 46, urgent: true), session(100)]),
            account("kimi", title: "Kimi Code · 日本語のとても長いアカウント名です", plan: "Allegretto", limits: [Limit(used: 0.2, resetsIn: 160, pace: 2)]),
        ]
        let nine = ["claude", "codex", "copilot", "grok", "zai", "kimi", "opencode-go", "jetbrains", "muse"].enumerated().map { index, id in
            account(id, title: ["Claude", "ChatGPT Codex", "GitHub Copilot", "Grok", "Z.AI", "Kimi Code", "OpenCode Go", "JetBrains AI", "Muse"][index],
                    limits: [Limit(used: Double(index * 12), resetsIn: Double(12 + index * 9), pace: 50), session(Double(90 - index * 9), in: Double(index) * 0.5 + 0.5)])
        }
        let expired = [
            account("claude", title: "Claude", plan: "Pro", limits: [Limit(used: 38, resetsIn: 91)], updated: -30, signInExpired: true),
            account("zai", title: "Z.AI", limits: [Limit(used: 55, resetsIn: 30)], error: "network"),
            account("muse", title: "Muse", limits: []),
        ]
        let full = [
            account("claude", title: "Claude", plan: "Max 5x", limits: [Limit(used: 100, resetsIn: 43, pace: 74, urgent: true), session(100)]),
            account("codex", title: "ChatGPT Codex", plan: "Plus", limits: [Limit(used: 100, resetsIn: 118, pace: 30, urgent: true)]),
        ]
        return [
            Scene(name: "typical", model: model(typical, outlook: outlook("runningOut", typical[3], in: 9, roomiest: typical[1]))),
            Scene(name: "expanded", model: model(typical), configure: { $0.toggle(typical[0].id) }),
            Scene(name: "hub-empty", model: onHub([])),
            Scene(name: "hub-waiting", model: onHub([], health: .unknown, hasState: false)),
            Scene(name: "hub-unknown-provider", model: onHub(typical, unknown: [stranger])),
            Scene(name: "hub-only-unknown-provider", model: onHub([], unknown: [stranger])),
            Scene(name: "hub-update", model: onHub(typical, state: hub(.idle))),
            Scene(name: "hub-off", model: onHub(typical, health: .unreachable)),
            Scene(name: "hub-off-and-empty", model: onHub([], health: .unreachable, hasState: false)),
            Scene(name: "resets", model: model(typical), configure: { $0.toggle(typical[1].id) }),
            resetScene("reset-confirm", RedeemUiConfirm(pool: resets(2).pools[0], canGoBack: false, keepsWeeklyDay: false, mayHaveUsedOne: false, usedAtEpochSeconds: nil)),
            resetScene("reset-confirm-another", RedeemUiConfirm(pool: resets(2).pools[0], canGoBack: false, keepsWeeklyDay: false, mayHaveUsedOne: true, usedAtEpochSeconds: nil)),
            resetScene("reset-confirm-in-doubt", RedeemUiConfirm(pool: resets(2).pools[0], canGoBack: false, keepsWeeklyDay: false, mayHaveUsedOne: false, usedAtEpochSeconds: KotlinLong(longLong: Int64(now.timeIntervalSince1970) - 600))),
            resetScene("reset-changed", RedeemUiFinished(outcome: "changed", resetsLeft: nil, retryAfterEpochSeconds: nil, canTryAgain: true, canCheckAgain: false, canUseAnother: false)),
            resetScene("reset-hub-away", RedeemUiFinished(outcome: "hubAway", resetsLeft: nil, retryAfterEpochSeconds: nil, canTryAgain: true, canCheckAgain: false, canUseAnother: false)),
            Scene(name: "hub-resets-unchecked", model: onHub(typical, unchecked: [typical[0].id, typical[1].id])),
            Scene(name: "resets-held", model: { let model = model(typical); model.hubMove = move(lost: [typical[1].providerName]); return model }(), configure: { $0.toggle(typical[1].id) }),
            Scene(name: "hub-move-stuck", model: { let model = onHub(typical); model.hubMove = move(.asking, problem: .unreachable); return model }()),
            Scene(name: "hub-uses-resets", model: onHub(typical, useResets: 30), configure: { $0.toggle(typical[1].id) }),
            resetScene("reset-unconfirmed", RedeemUiFinished(outcome: "unconfirmed", resetsLeft: nil, retryAfterEpochSeconds: nil, canTryAgain: true, canCheckAgain: false, canUseAnother: true)),
            resetScene("reset-working", RedeemUiResetting(pool: resets(2).pools[0])),
            Scene(name: "reset-by-itself", model: model(typical), configure: { state in
                state.toggle(typical[1].id)
                state.model.automaticResetAccountId = typical[1].id
                state.model.automaticResets[typical[1].id] = now.addingTimeInterval(-86_400)
            }),
            Scene(name: "reset-failed", model: model(typical), configure: { state in
                state.toggle(typical[1].id)
                state.model.automaticFailures[typical[1].id] = "The ChatGPT Codex reset is not used yet"
            }),
            Scene(name: "changed", model: model(typical), configure: { state in
                state.didClose()
                state.model.overview = model([
                    account("claude", title: "Claude", plan: "Max 20x", limits: [Limit(used: 81, resetsIn: 91, pace: 46), session(18)]),
                    account("codex", title: "ChatGPT Codex", plan: "Pro", limits: [Limit(used: 2, resetsIn: 118, pace: 5), session(4)]),
                ]).overview
                state.prepareToOpen()
            }),
            Scene(name: "resets-long-names", model: model([
                account("claude", title: "Claude", plan: "Max 20x", limits: [Limit(used: 34, resetsIn: 91, pace: 46), session(18)], resets: launchResets()),
            ]), configure: { $0.toggle($0.model.accounts[0].id) }),
            Scene(name: "resets-unclear", model: onHub([
                account("codex", title: "ChatGPT Codex", plan: "Pro", limits: [Limit(used: 21, resetsIn: 118, pace: 33)], resets: resets(0, isUnclear: true)),
            ]), configure: { $0.toggle($0.model.accounts[0].id) }),
            zCodeScene("hub-zcode", ServiceSignInUiIdle.shared),
            zCodeScene("hub-zcode-waiting", ServiceSignInUiWaiting(url: "https://example.com", opened: 1)),
            zCodeScene("hub-zcode-failed", ServiceSignInUiFailed(error: "notRead")),
            Scene(name: "cursor-included", model: model([grok(cursor: nil, sharesCursor: true)]), configure: { $0.toggle($0.model.accounts[0].id) }),
            Scene(name: "cursor-unread", model: model([grok(cursor: "readFailed")]), configure: { $0.toggle($0.model.accounts[0].id) }),
            Scene(name: "ahead", model: model(typical), configure: { $0.lookAhead(to: now.addingTimeInterval(95 * 3600)) }),
            Scene(name: "used", model: model(typical, display: "used")),
            Scene(name: "one", model: model([typical[0]])),
            Scene(name: "monthly", model: model([
                account("opencode-go", title: "OpenCode Go", limits: [
                    Limit(used: 38, resetsIn: 91, pace: 46), Limit(id: "monthly", label: "Monthly", kind: "monthly", used: 71, resetsIn: 300, pace: 60),
                ]),
            ])),
            Scene(name: "nine", model: model(nine)),
            Scene(name: "long-names", model: model(longNames, outlook: outlook("limitReached", longNames[0], in: 91, roomiest: longNames[1])), configure: { $0.toggle(longNames[0].id) }),
            Scene(name: "expired", model: model(expired, outlook: outlook("signInNeeded", expired[0])), configure: { $0.toggle(expired[0].id) }),
            Scene(name: "full", model: model(full, outlook: outlook("limitReached", full[0], in: 43))),
            Scene(name: "demo", model: model(typical, isDemo: true)),
        ]
    }
}

private extension WindowUi {
    var isOut: Bool { usedPercent >= 100 && !isUnlimited && !isInformational }
}
