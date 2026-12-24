import AppKit
import HeadroomKit

/// What the menu bar item shows.
enum StatusStyle: String, CaseIterable, Identifiable {
    /// One small column per account.
    case skyline
    /// The account to mind most: its provider's logo and its percentage.
    case tightest
    /// The next account to reset, and the time left until then.
    case nextReset

    static let key = "menuBarStyle"

    var id: String { rawValue }

    var title: LocalizedStringResource {
        switch self {
        case .skyline: "Skyline"
        case .tightest: "Tightest limit"
        case .nextReset: "Next reset"
        }
    }

    var detail: LocalizedStringResource {
        switch self {
        case .skyline: "One column per account, filled as the bars in the panel are."
        case .tightest: "The account that runs out first, or else the one with the least left."
        case .nextReset: "The next account to reset, and how long that takes."
        }
    }
}

/// One column of the menu bar's skyline.
struct Column: Equatable {
    /// How high it is filled, from 0 to 1: the share used, or left, just as the panel's bars.
    var level: Double
    /// The account is at its limit, or runs out before its reset.
    var isInTrouble = false
    /// Its numbers cannot be trusted now, so it is drawn faint.
    var stale = false
    static let limit = 5
}

/// What the menu bar item draws, worked out from the state and nothing else.
enum StatusContent: Equatable {
    /// Headroom's own mark: no account yet, so no numbers.
    case mark
    case skyline([Column])
    /// A provider's logo, and a few characters about its account.
    case account(ProviderUi?, text: String)

    /// What the accounts are like, now or at the moment that the panel's rail is at.
    struct Moment {
        var outlook: OutlookUi?
        var windows: [ProjectedWindowUi] = []
        var nextReset: (accountId: String, date: Date)?

        func window(_ window: WindowUi?, of account: AccountUi) -> ProjectedWindowUi? {
            windows.first { $0.accountId == account.id && $0.windowId == window?.id }
        }

        func used(_ window: WindowUi?, of account: AccountUi) -> Double {
            self.window(window, of: account)?.usedPercent ?? window?.usedPercent ?? 0
        }

        /// The limits of an account that stop all work on it, when they are in trouble.
        func troubled(_ account: AccountUi) -> [WindowUi] {
            [account.primary, account.windows.first { $0.kind == "session" }].compactMap { $0 }
                .filter { window($0, of: account)?.isInTrouble ?? false }
        }
    }

    init(
        style: StatusStyle, accounts: [AccountUi], isDemo: Bool, showsLeft: Bool, moment: Moment,
        provider: (String) -> ProviderUi?, now: Date
    ) {
        func shown(_ used: Double) -> Double { min(max(showsLeft ? 100 - used : used, 0), 100) }
        let measured = accounts.filter { $0.primary != nil }
        guard !isDemo, !measured.isEmpty else {
            self = .mark
            return
        }
        switch style {
        case .skyline:
            self = .skyline(measured.prefix(Column.limit).map { account in
                Column(
                    level: shown(moment.used(account.primary, of: account)) / 100,
                    isInTrouble: !moment.troubled(account).isEmpty,
                    stale: account.signInExpired
                )
            })
        case .tightest:
            guard let tightest = Self.tightest(measured, at: moment) else {
                self = .mark
                return
            }
            self = .account(provider(tightest.account.providerId), text: Words.percent(shown(tightest.used)))
        case .nextReset:
            guard let next = moment.nextReset, next.date > now else {
                self = .mark
                return
            }
            let account = accounts.first { $0.id == next.accountId }
            self = .account(account.flatMap { provider($0.providerId) }, text: Words.brief(until: next.date, now: now))
        }
    }

    /// The account that the panel's headline names, or else the one with the least left.
    private static func tightest(_ accounts: [AccountUi], at moment: Moment) -> (account: AccountUi, used: Double)? {
        if let outlook = moment.outlook, Words.isTroubled(outlook), let account = accounts.first(where: { $0.id == outlook.accountId }) {
            let window = moment.troubled(account).max { moment.used($0, of: account) < moment.used($1, of: account) }
            return (account, moment.used(window ?? account.primary, of: account))
        }
        return accounts
            .filter { !$0.signInExpired && $0.primary?.isUnlimited == false && $0.primary?.isInformational == false }
            .map { ($0, moment.used($0.primary, of: $0)) }
            .max { $0.1 < $1.1 }
    }
}

extension AppModel {
    /// What the menu bar shows in a style. With a `projection` it shows the moment that the panel's
    /// rail is at, along with the panel.
    func statusContent(_ style: StatusStyle, showsLeft: Bool, projection: ProjectionUi? = nil, now: Date) -> StatusContent {
        StatusContent(
            style: style, accounts: accounts, isDemo: isDemo, showsLeft: showsLeft,
            moment: .init(
                outlook: projection?.outlook ?? horizon?.outlook, windows: projection?.windows ?? horizon?.windows ?? [],
                nextReset: overview?.nextReset.map { ($0.accountId, Date(epochSeconds: $0.resetsAtEpochSeconds)) }
            ),
            provider: provider, now: now
        )
    }
}
