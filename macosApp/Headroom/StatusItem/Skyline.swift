import AppKit
import HeadroomKit

/// What the menu bar item shows.
enum StatusStyle: String, CaseIterable, Identifiable {
    /// One small column per account.
    case skyline
    /// The account closest to its limit: a ring and its percentage.
    case tightest
    /// The time left until the next reset.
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
        case .tightest: "The account that is closest to its limit."
        case .nextReset: "The time until a limit resets."
        }
    }
}

/// One column of the menu bar's skyline.
struct Column: Equatable {
    /// How high it is filled, from 0 to 1: the share used, or left, just as the panel's bars.
    var level: Double
    /// The account is close to its limit, or at it.
    var urgent = false
    /// Its numbers cannot be trusted now, so it is drawn faint.
    var stale = false
    static let limit = 5
}

/// What the menu bar item draws, worked out from the state and nothing else.
enum StatusContent: Equatable {
    /// Headroom's own mark: no account yet, so no numbers.
    case mark
    case skyline([Column])
    case ring(level: Double, text: String)
    case text(String)

    /// With a `projection` it shows the moment the panel's rail is at, along with the panel.
    init(
        style: StatusStyle, accounts: [AccountUi], isDemo: Bool, showsLeft: Bool, nextReset: Date?,
        projection: ProjectionUi? = nil, now: Date
    ) {
        func projected(_ account: AccountUi) -> ProjectedWindowUi? {
            projection?.windows.first { $0.accountId == account.id && $0.windowId == account.primary?.id }
        }
        func used(_ account: AccountUi) -> Double { projected(account)?.usedPercent ?? account.primary?.usedPercent ?? 0 }
        let measured = accounts.filter { $0.primary != nil }
        guard !isDemo, !measured.isEmpty else {
            self = .mark
            return
        }
        switch style {
        case .skyline:
            self = .skyline(measured.prefix(Column.limit).map { account in
                let used = used(account)
                return Column(
                    level: min(max(showsLeft ? 100 - used : used, 0), 100) / 100,
                    urgent: projected(account)?.needsAttention ?? account.primary?.needsAttention ?? false,
                    stale: account.signInExpired
                )
            })
        case .tightest:
            let tightest = measured
                .filter { !$0.signInExpired && $0.primary?.isUnlimited == false && $0.primary?.isInformational == false }
                .map(used).max()
            guard let tightest else {
                self = .mark
                return
            }
            let shown = min(max(showsLeft ? 100 - tightest : tightest, 0), 100)
            self = .ring(level: shown / 100, text: Words.percent(shown))
        case .nextReset:
            guard let nextReset, nextReset > now else {
                self = .mark
                return
            }
            self = .text(Words.brief(until: nextReset, now: now))
        }
    }
}
