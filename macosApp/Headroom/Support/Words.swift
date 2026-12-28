import Foundation
import HeadroomKit

/// The panel's sentences.
enum Words {
    /// "1 spare reset" or "2 spare resets": one that the user can use at any time, unlike the reset
    /// that every limit has on its day. Not left to macOS, whose grammar makes that "2 spare reset".
    static func spareResets(_ count: Int32) -> String {
        count == 1 ? String(localized: "1 spare reset") : String(localized: "\(count) spare resets")
    }

    /// The top of the panel: a short sentence about the accounts, and a line that adds to it. The
    /// name is apart, since only the name may be cut when it is long.
    struct Headline: Equatable {
        var name: String?
        var phrase: String
        var detail: String
        /// Shows after `detail` when there is room for all of it.
        var more: String?

        var sentence: String { name.map { "\($0) \(phrase)" } ?? phrase }
    }

    static func headline(_ horizon: HorizonUi?, isDemo: Bool = false, spareResets: Int32 = 0, now: Date) -> Headline {
        guard let horizon else { return Headline(phrase: String(localized: "Getting your limits"), detail: " ") }
        let outlook = horizon.outlook
        if isDemo {
            return Headline(name: name(outlook), phrase: phrase(outlook),
                            detail: String(localized: "Sample numbers. Add an account to see yours."))
        }
        // The horizon is up to a minute old, so its first reset can have passed.
        let next = horizon.events.first { !$0.sessionOnly && $0.date > now }.map {
            String(localized: "\($0.accountTitle) resets next, \(until($0.date, now: now))")
        }
        let date = outlook.atEpochSeconds.map { Date(epochSeconds: $0.int64Value) }
        let detail = switch outlook.kind {
        // It is past, and the provider has not said so yet.
        case "limitReached": date.map { $0 > now ? String(localized: "Back \(until($0, now: now))") : String(localized: "Reset \(moment($0, now: now))") }
        case "runningOut": date.map { String(localized: "At its limit \(around($0, now: now))") }
        default: next
        }
        let help = isTroubled(outlook) && spareResets > 0 ? Self.spareResets(spareResets) : nil
        let other = help ?? (name(outlook) == nil ? nil : alternative(outlook))
        return Headline(name: name(outlook), phrase: phrase(outlook),
                        detail: detail ?? other ?? " ", more: detail == nil ? nil : other)
    }

    /// The headline while there is nothing to show from the user's hub.
    static func headline(ofEmptyHub hub: HubLiveUi) -> Headline {
        guard hub.hasState else { return Headline(phrase: String(localized: "Waiting for your hub"), detail: " ") }
        return hub.unknownAccounts.isEmpty
            ? Headline(phrase: String(localized: "No accounts on your hub"),
                       detail: hub.canSignIn ? String(localized: "Add the first one here.") : String(localized: "Add them in its dashboard."))
            : Headline(phrase: String(localized: "Headroom needs an update"), detail: String(localized: "It does not know the accounts on your hub."))
    }

    /// Names the accounts of the hub that only a newer Headroom can show.
    static func unknown(_ accounts: [UnknownAccountUi]) -> String {
        let names = Set(accounts.map(\.providerName)).sorted().formatted(.list(type: .and))
        return String(localized: "Update Headroom to see \(names).")
    }

    /// The headline at a moment to come: whether anything stops the user by then. `outages` are the
    /// times that an account is out, as the forecast of now has them, soonest first.
    static func headline(ahead projection: ProjectionUi, outages: [OutageUi], now: Date) -> Headline {
        let date = Date(epochSeconds: projection.atEpochSeconds)
        if let out = outages.first(where: { $0.from <= date && $0.until.map { $0 > date } ?? true }) {
            return Headline(name: out.accountTitle, phrase: String(localized: "is at its limit"),
                            detail: out.until.map { String(localized: "Back \(moment($0, now: now))") } ?? String(localized: "No reset time given"))
        }
        if let next = outages.first(where: { $0.from > date }) {
            return Headline(phrase: String(localized: "Nothing runs out by \(moment(date, now: now))"),
                            detail: String(localized: "\(next.accountTitle) at its limit \(around(next.from, now: now))"))
        }
        if let last = outages.last {
            return Headline(phrase: phrase(projection.outlook), detail: String(localized: "\(last.accountTitle) was out from \(moment(quarter(last.from), now: now))"))
        }
        return projection.outlook.kind == "unknown"
            ? Headline(phrase: phrase(projection.outlook), detail: " ")
            : Headline(phrase: String(localized: "Nothing runs out by \(moment(date, now: now))"), detail: String(localized: "If you keep this pace"))
    }

    /// Whether the headline is about an account that is out, or runs out before its reset. One that is
    /// only nearly used up lasts, and is no news.
    static func isTroubled(_ outlook: OutlookUi) -> Bool { ["limitReached", "runningOut"].contains(outlook.kind) }

    private static func name(_ outlook: OutlookUi) -> String? {
        isTroubled(outlook) || outlook.kind == "signInNeeded" ? outlook.accountTitle : nil
    }

    private static func phrase(_ outlook: OutlookUi) -> String {
        switch outlook.kind {
        case "clear", "tight":
            (outlook.tightestUsedPercent?.doubleValue ?? 100) < 70 ? String(localized: "Plenty of headroom") : String(localized: "Enough headroom")
        case "limitReached": String(localized: "is at its limit")
        case "runningOut": String(localized: "is running out")
        case "signInNeeded": String(localized: "is signed out")
        default: String(localized: "No numbers yet")
        }
    }

    /// Where there is room when an account has none: "Codex has 82% left".
    private static func alternative(_ outlook: OutlookUi) -> String? {
        guard let title = outlook.roomiestAccountTitle, outlook.roomiestAccountId != outlook.accountId,
              let left = outlook.roomiestLeftPercent?.doubleValue, left >= 25
        else { return nil }
        return String(localized: "\(title) has \(percent(left)) left")
    }

    /// "18:00" today, "Tue 18:00", or "11 Oct" when it is further away. Never "tomorrow", which means
    /// another day once the timeline is at one.
    static func moment(_ date: Date, now: Date = .now, calendar: Calendar = .current) -> String {
        let time = time(date, locale: calendar.locale ?? .current)
        if calendar.isDate(date, inSameDayAs: now) { return time }
        return Formats.short(date, now: now)
    }

    /// "Today 20:00" or "Saturday 08:15", in full for VoiceOver.
    static func spokenMoment(_ date: Date, now: Date, calendar: Calendar = .current) -> String {
        let time = time(date, locale: calendar.locale ?? .current)
        if calendar.isDate(date, inSameDayAs: now) { return String(localized: "Today \(time)") }
        let isThisWeek = date < calendar.date(byAdding: .day, value: 7, to: calendar.startOfDay(for: now)) ?? now
        let day = date.formatted(isThisWeek ? .dateTime.weekday(.wide) : .dateTime.weekday(.wide).day().month(.wide))
        return "\(day) \(time)"
    }

    /// "07:00" or "7:00 AM". Some 24-hour regions write "7:00" for a time alone and "07:00" next to
    /// a day, and the panel shows both.
    static func time(_ date: Date, locale: Locale = .current) -> String {
        let isDayLong = locale.hourCycle == .zeroToTwentyThree
        return date.formatted(.dateTime.hour(isDayLong ? .twoDigits(amPM: .omitted) : .defaultDigits(amPM: .abbreviated)).minute(.twoDigits).locale(locale))
    }

    /// "in 3h 20m" when it is a few hours away, and else the moment itself. Further ahead the
    /// minutes are noise, and moments are easier to compare from row to row.
    static func until(_ date: Date, now: Date) -> String {
        let left = date.timeIntervalSince(now)
        guard left > 0, left < 6 * 3600 else { return moment(date, now: now) }
        let minutes = Int((left / 60).rounded(.up))
        if minutes < 60 { return String(localized: "in \(minutes) min") }
        let (hours, rest) = minutes.quotientAndRemainder(dividingBy: 60)
        return rest == 0 ? String(localized: "in \(hours)h") : String(localized: "in \(hours)h \(rest)m")
    }

    /// The time left for the menu bar, in its largest unit: "48m", "20h", "3d".
    static func brief(until date: Date, now: Date) -> String {
        let minutes = Int(max(date.timeIntervalSince(now) / 60, 0).rounded(.up))
        // A large unit is only used once rounding to it says little that is wrong.
        if minutes < 100 { return String(localized: "\(minutes)m") }
        let hours = Int((Double(minutes) / 60).rounded())
        return hours < 72 ? String(localized: "\(hours)h") : String(localized: "\(Int((Double(minutes) / 1440).rounded()))d")
    }

    /// Where a limit is heading at its average rate, or nil when it is too early to say. `runsOutAt` is
    /// HeadroomKit's, which decides whether it runs out at all, and `from` is the moment that `used`
    /// and `expected` belong to.
    static func forecast(used: Double, expected: Double, runsOutAt: Date?, resetsAt: Date, showsLeft: Bool, from: Date, now: Date) -> String? {
        guard used < 100, resetsAt > from else { return nil }
        if let runsOutAt { return String(localized: "At this pace, at its limit \(around(runsOutAt, now: now))") }
        guard expected >= 5 else { return nil }
        let atReset = used / expected * 100
        // Over an even pace, but by so little that it is no more than a guess.
        guard atReset < 99 else { return String(localized: "At this pace, just enough until the reset") }
        let shown = percent(showsLeft ? 100 - atReset : atReset)
        return showsLeft ? String(localized: "At this pace, \(shown) left at the reset") : String(localized: "At this pace, \(shown) used at the reset")
    }

    /// A forecast is not worth more than a quarter of an hour: "around 18:15". It is rounded down,
    /// so it never names a time after the reset that comes first, and one within minutes is "in 3 min".
    static func around(_ date: Date, now: Date) -> String {
        let quarter = quarter(date)
        return quarter > now ? String(localized: "around \(moment(quarter, now: now))") : until(max(date, now.addingTimeInterval(1)), now: now)
    }

    private static func quarter(_ date: Date) -> Date {
        Date(timeIntervalSince1970: (date.timeIntervalSince1970 / 900).rounded(.down) * 900)
    }

    /// A whole percentage that never hides a limit: 99.6 used is 99%, since it is not full yet, and
    /// 0.3 used is 1%. Next to nothing is nothing, such as what a second after a reset uses.
    static func whole(_ percent: Double) -> Int {
        switch percent {
        case ...0.005: 0
        case 99.995...: 100
        default: min(max(Int(percent.rounded()), 1), 99)
        }
    }

    static func percent(_ value: Double) -> String {
        (Double(whole(value)) / 100).formatted(.percent.precision(.fractionLength(0)))
    }

    static func updated(_ date: Date?, now: Date) -> String {
        guard let date else { return String(localized: "Not updated yet") }
        let minutes = Int(now.timeIntervalSince(date) / 60)
        switch minutes {
        case ..<1: return String(localized: "Updated just now")
        case ..<60: return String(localized: "Updated \(minutes) min ago")
        case ..<(48 * 60): return String(localized: "Updated \(minutes / 60) h ago")
        default: return String(localized: "Updated \(Formats.long(date))")
        }
    }
}

extension String {
    /// "Resets 07:00" after a comma.
    var sentenceContinued: String { prefix(1).localizedLowercase + dropFirst() }
}

extension OutageUi {
    var from: Date { Date(epochSeconds: fromEpochSeconds) }
    var until: Date? { untilEpochSeconds.map { Date(epochSeconds: $0.int64Value) } }
}
