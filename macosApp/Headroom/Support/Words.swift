import Foundation
import HeadroomKit

/// The panel's sentences.
enum Words {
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

    static func headline(_ horizon: HorizonUi?, isDemo: Bool = false, now: Date) -> Headline {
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
        case "tight": date.map { $0 > now ? String(localized: "Resets \(until($0, now: now))") : String(localized: "Reset \(moment($0, now: now))") }
        default: next
        }
        let other = name(outlook) == nil ? nil : alternative(outlook)
        return Headline(name: name(outlook), phrase: phrase(outlook),
                        detail: detail ?? other ?? " ", more: detail == nil ? nil : other)
    }

    /// The headline at a moment to come. It is a guess, and says so.
    static func headline(ahead projection: ProjectionUi, now: Date) -> Headline {
        let date = Date(epochSeconds: projection.atEpochSeconds)
        return Headline(name: name(projection.outlook), phrase: phrase(projection.outlook),
                        detail: String(localized: "\(moment(date, now: now).sentenceStart), at this pace"))
    }

    private static func name(_ outlook: OutlookUi) -> String? {
        ["limitReached", "runningOut", "tight", "signInNeeded"].contains(outlook.kind) ? outlook.accountTitle : nil
    }

    private static func phrase(_ outlook: OutlookUi) -> String {
        switch outlook.kind {
        case "clear": (outlook.tightestUsedPercent?.doubleValue ?? 0) < 70 ? String(localized: "Plenty of headroom") : String(localized: "Enough headroom")
        case "limitReached": String(localized: "is at its limit")
        case "runningOut": String(localized: "is running out")
        case "tight": String(localized: "is near its limit")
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

    /// "18:00" today, "tomorrow 18:00", "Tue 18:00", or "11 Oct" when it is further away.
    static func moment(_ date: Date, now: Date = .now, calendar: Calendar = .current) -> String {
        let time = time(date, locale: calendar.locale ?? .current)
        if calendar.isDate(date, inSameDayAs: now) { return time }
        if let tomorrow = calendar.date(byAdding: .day, value: 1, to: now), calendar.isDate(date, inSameDayAs: tomorrow) {
            return String(localized: "tomorrow \(time)")
        }
        return Formats.short(date, now: now)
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

    /// Where a limit is heading at its average rate so far, or nil when it is too early to say.
    static func forecast(used: Double, expected: Double, resetsAt: Date, showsLeft: Bool, now: Date) -> String? {
        guard expected >= 5, expected < 100, used < 100, resetsAt > now else { return nil }
        let atReset = used / expected * 100
        guard atReset >= 100 else {
            let shown = percent(showsLeft ? 100 - atReset : atReset)
            return showsLeft ? String(localized: "At this pace, \(shown) left at the reset") : String(localized: "At this pace, \(shown) used at the reset")
        }
        let elapsed = resetsAt.timeIntervalSince(now) * expected / (100 - expected)
        let limit = now.addingTimeInterval((100 - used) / used * elapsed)
        return String(localized: "At this pace, at its limit \(around(limit, now: now))")
    }

    /// A forecast is not worth more than a quarter of an hour: "around 18:15". It is rounded down,
    /// so it never names a time after the reset that comes first, and one within minutes is "in 3 min".
    static func around(_ date: Date, now: Date) -> String {
        let quarter = Date(timeIntervalSince1970: (date.timeIntervalSince1970 / 900).rounded(.down) * 900)
        return quarter > now ? String(localized: "around \(moment(quarter, now: now))") : until(max(date, now.addingTimeInterval(1)), now: now)
    }

    /// A whole percentage that never hides a limit: 99.6 used is 99%, since it is not full yet, and
    /// 0.3 used is 1%.
    static func whole(_ percent: Double) -> Int {
        switch percent {
        case ...0: 0
        case 100...: 100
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
    /// "tomorrow 07:00" as the start of a line.
    var sentenceStart: String { prefix(1).localizedUppercase + dropFirst() }
}
