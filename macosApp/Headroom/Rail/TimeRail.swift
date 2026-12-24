import HeadroomKit
import SwiftUI

/// The week ahead, with every reset on it. Moving along it shows the accounts as they would be at
/// that moment, and "Now" at its start brings back the present. The resets are magnetic, as they
/// are the moments worth looking at.
///
/// It has three lanes, so nothing covers anything: the resets above the track, the handle on it, and
/// the times below it.
struct TimeRail: View {
    let horizon: HorizonUi
    var isFocused = false
    @Environment(PanelState.self) private var state
    @Environment(\.calm) private var calm
    @Environment(\.colorScheme) private var colorScheme
    @State private var width: CGFloat = PanelController.cardWidth - 2 * PanelCard.margin
    /// Where the pointer is while it only looks.
    @State private var pointer: Double?

    /// How close the pointer gets to a reset, from the left and from the right, before it snaps to it.
    private static let reach = (before: 2.0, after: 6.0)
    private static let marker = 18.0
    private static let markers = 12.0
    private static let line = 34.0
    private static let labels = 52.0
    private static let height = 62.0

    var body: some View {
        let labels = labelled
        ZStack(alignment: .topLeading) {
            track
            ForEach(ticks, id: \.self) { day in
                Capsule().fill(.primary.opacity(0.62)).frame(width: 1, height: 9).position(x: x(day), y: Self.line)
            }
            ForEach(sessions, id: \.self) { event in
                Circle()
                    .fill(.primary.opacity(0.75))
                    .frame(width: 5, height: 5)
                    .help(event.tooltip)
                    .position(x: x(event.date), y: Self.line)
            }
            ForEach(spots) { spot in
                Stem(from: spot.x, to: spot.moment, top: Self.markers + Self.marker / 2, bottom: Self.line)
                    .stroke(.primary.opacity(0.62), lineWidth: 1)
            }
            .allowsHitTesting(false)
            ForEach(spots) { spot in
                Marker(event: spot.event, isRinged: isRinged(spot.event), size: Self.marker)
                    .position(x: spot.x, y: Self.markers)
            }
            Handle(isMoving: state.ahead != nil, isHovered: pointer != nil, isFocused: isFocused)
                .position(x: x(state.ahead ?? scale.start), y: Self.line)
                .animation(state.barAnimation(calm: calm), value: state.ahead)
            ForEach(labels.days, id: \.day) { label in
                RailLabel(text: label.text)
                    .foregroundStyle(.quietInk)
                    .position(x: label.x, y: Self.labels)
                    .accessibilityHidden(true)
            }
            if let moment = labels.moment {
                RailLabel(text: moment.text, isStrong: state.ahead != nil)
                    .foregroundStyle(state.ahead == nil ? .quietInk : Color.primary)
                    .position(x: moment.x, y: Self.labels)
                    .accessibilityHidden(true)
            }
            NowButton(isAway: state.ahead != nil) { state.lookAhead(to: nil) }
                .frame(width: Self.nowWidth, height: 18)
                .position(x: Self.nowWidth / 2, y: Self.labels)
        }
        .frame(height: Self.height, alignment: .topLeading)
        .onGeometryChange(for: CGFloat.self, of: \.size.width) { width = $0 }
        .contentShape(.rect)
        .gesture(drag)
        .onContinuousHover { phase in
            pointer = switch phase {
            case let .active(location): location.x
            case .ended: nil
            }
        }
        .onChange(of: state.isShown) { if !state.isShown { pointer = nil } }
        .pointerStyle(state.isDraggingRail ? .grabActive : .grabIdle)
        .accessibilityElement(children: .contain)
        .accessibilityLabel("Timeline")
    }

    // MARK: Geometry

    private var scale: RailScale {
        RailScale(start: Date(epochSeconds: horizon.nowEpochSeconds), end: Date(epochSeconds: horizon.endEpochSeconds))
    }

    private var inset: Double { Self.marker / 2 }

    private func x(_ date: Date) -> Double { inset + scale.fraction(of: date) * (width - 2 * inset) }

    private func date(at x: Double) -> Date { scale.date(at: (x - inset) / max(width - 2 * inset, 1)) }

    private struct Spot: Identifiable {
        let event: RailEventUi
        /// Where the marker is, which can be beside its moment.
        let x: Double
        let moment: Double
        var id: RailEventUi { event }
    }

    private var spots: [Spot] {
        let events = resets
        let moments = events.map { x($0.date) }
        let places = RailLayout.spread(moments, width: Self.marker + 2, in: inset ... max(width - inset, inset))
        return events.indices.map { Spot(event: events[$0], x: places[$0], moment: moments[$0]) }
    }

    private var resets: [RailEventUi] { horizon.events.filter { !$0.sessionOnly } }

    /// A session comes back in hours, so it is a dot and has no marker.
    private var sessions: [RailEventUi] { horizon.events.filter(\.sessionOnly) }

    private var ticks: [Date] { scale.days().filter { x($0) <= width - inset } }

    // MARK: Labels

    private static let nowWidth = RailLabel.width(String(localized: "Now"), isStrong: true) + 12

    private struct Labels {
        struct Day {
            let day: Date
            let text: String
            let x: Double
        }

        var days: [Day] = []
        var moment: (text: String, x: Double)?
    }

    /// The labels that show, none of which touch. The time under the handle goes first, or the one
    /// under the pointer, and then the days that have room.
    private var labelled: Labels {
        var labels = Labels()
        var taken = [0 ... Self.nowWidth]
        if let date = state.ahead ?? preview {
            let text = Words.moment(date, now: scale.start)
            let size = RailLabel.width(text, isStrong: true)
            let place = RailLayout.label(at: x(date), width: size, after: Self.nowWidth, end: width)
            labels.moment = (text, place)
            taken.append(place - size / 2 ... place + size / 2)
        }
        for day in ticks {
            let text = day.formatted(.dateTime.weekday(.abbreviated))
            let size = RailLabel.width(text)
            let range = x(day) - size / 2 ... x(day) + size / 2
            guard range.upperBound <= width, !taken.contains(where: { RailLayout.touches($0, range) }) else { continue }
            labels.days.append(.init(day: day, text: text, x: x(day)))
            taken.append(range)
        }
        return labels
    }

    /// The moment under a pointer that is not dragging. At the handle itself it is just now.
    private var preview: Date? {
        guard state.ahead == nil, let pointer, pointer > x(scale.start) + Self.marker else { return nil }
        return moment(at: pointer)
    }

    // MARK: Parts

    private var track: some View {
        ZStack(alignment: .leading) {
            Capsule().fill(.primary.opacity(LevelBar.railOpacity(colorScheme)))
            Capsule().fill(.primary)
                .frame(width: max(x(state.ahead ?? scale.start) - inset, 0))
                .animation(state.barAnimation(calm: calm), value: state.ahead)
        }
        .frame(width: max(width - 2 * inset, 0), height: 3)
        .position(x: width / 2, y: Self.line)
        .accessibilityRepresentation {
            Slider(value: hours, in: 0 ... max((scale.span / 3600).rounded(.down), 1), step: 1) { Text("Look ahead") }
                .accessibilityValue(Text(verbatim: state.spokenMoment(now: scale.start)))
                .accessibilityHint("Shows your limits at a later moment, at this pace")
        }
    }

    /// How far ahead the rail is, for a slider. Its steps are the ones of the arrow keys.
    private var hours: Binding<Double> {
        let now = (state.ahead ?? scale.start).timeIntervalSince(scale.start) / 3600
        return Binding(get: { now }, set: { new in
            if abs(new - now) > 2 {
                state.lookAhead(to: new < 1 ? nil : scale.start.addingTimeInterval(new * 3600))
            } else if new != now {
                state.stepRail(forward: new > now)
            }
        })
    }

    // MARK: Moving

    private var drag: some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { value in
                state.isDraggingRail = true
                let new = moment(at: value.location.x)
                guard new != state.ahead else { return }
                // Now itself is not a look ahead.
                let crossed = state.lookAhead(to: new.timeIntervalSince(scale.start) < 60 ? nil : new)
                if crossed > 0 { NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now) }
            }
            .onEnded { _ in state.isDraggingRail = false }
    }

    /// The moment at a place on the rail, or the reset next to it.
    private func moment(at place: Double) -> Date {
        let resets = resets.map(\.date)
        return RailLayout.magnet(place, xs: resets.map(x), before: Self.reach.before, after: Self.reach.after).map { resets[$0] } ?? date(at: place)
    }

    /// The rail is at this reset, or the pointer rests on the account's row.
    private func isRinged(_ event: RailEventUi) -> Bool {
        state.ahead.map { $0 == event.date } ?? (state.hoveredId == event.accountId)
    }
}

extension RailEventUi {
    var date: Date { Date(epochSeconds: atEpochSeconds) }

    var tooltip: String {
        "\(accountTitle) · \(windowLabels.formatted(.list(type: .and)))\n\(Formats.long(date))"
    }
}

/// From a marker down to its moment on the track. It ends upright, so the moment is easy to read
/// also when the marker had to move aside.
private struct Stem: Shape {
    let from: Double
    let to: Double
    let top: Double
    let bottom: Double

    func path(in _: CGRect) -> Path {
        Path { path in
            path.move(to: CGPoint(x: from, y: top))
            path.addLine(to: CGPoint(x: to, y: top + min(abs(from - to) / 2, 5)))
            path.addLine(to: CGPoint(x: to, y: bottom))
        }
    }
}

/// A reset on the rail: the provider's logo in its colour, with a ring when it is the one to look at.
private struct Marker: View {
    let event: RailEventUi
    let isRinged: Bool
    let size: Double
    @Environment(AppModel.self) private var model
    @Environment(PanelState.self) private var state

    var body: some View {
        // The bright colours of the dark palette, for a dark logo on them in both appearances.
        let colors = ProviderColors(providerId: event.providerId, colorScheme: .dark)
        Circle()
            .fill(colors.accent)
            .overlay {
                if let provider = model.provider(id: event.providerId) {
                    ProviderLogo(provider: provider).fill(colors.container).padding(size * 0.2)
                }
            }
            .frame(width: size, height: size)
            .background { if isRinged { Circle().strokeBorder(.primary, lineWidth: 1.5).padding(-3) } }
            .help(event.tooltip)
            // The row and its resets point at each other.
            .onHover { inside in
                if inside {
                    state.hoveredId = event.accountId
                } else if state.hoveredId == event.accountId {
                    state.hoveredId = nil
                }
            }
            // The slider names the account at a reset.
            .accessibilityHidden(true)
    }
}

/// Where on the rail the panel is.
private struct Handle: View {
    let isMoving: Bool
    let isHovered: Bool
    let isFocused: Bool

    var body: some View {
        Circle()
            .fill(.background)
            .overlay { Circle().strokeBorder(.primary, lineWidth: 3) }
            .frame(width: 13, height: 13)
            .scaleEffect(isMoving || isHovered ? 1.1 : 1)
            .shadow(color: .black.opacity(0.2), radius: 1.5, y: 0.5)
            .overlay { if isFocused { Circle().strokeBorder(.accentInk, lineWidth: 2).padding(-4) } }
            .animation(Motion.press, value: isMoving)
            .animation(Motion.press, value: isHovered)
            .allowsHitTesting(false)
    }
}

private struct RailLabel: View {
    let text: String
    var isStrong = false

    var body: some View {
        Text(verbatim: text)
            .font(.system(size: 10, weight: isStrong ? .semibold : .medium).monospacedDigit())
            .fixedSize()
    }

    /// As wide as the text is drawn, to know what fits before it is.
    static func width(_ text: String, isStrong: Bool = false) -> Double {
        let font = NSFont.monospacedDigitSystemFont(ofSize: 10, weight: isStrong ? .semibold : .medium)
        return (text as NSString).size(withAttributes: [.font: font]).width.rounded(.up)
    }
}

/// The start of the rail. Away from it, it is the way back.
private struct NowButton: View {
    let isAway: Bool
    let action: () -> Void
    @State private var isHovered = false

    var body: some View {
        if isAway {
            Button(action: action) {
                RailLabel(text: String(localized: "Now"), isStrong: true)
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
                    .background(.primary.opacity(isHovered ? 0.2 : 0.12), in: .capsule)
                    .overlay { FocusRing(shape: .capsule) }
                    .contentShape(.capsule)
            }
            .buttonStyle(PressableStyle())
            .onHover { isHovered = $0 }
            .pointerStyle(.default)
            .help("Back to now (Esc)")
            .accessibilityLabel("Back to now")
        } else {
            RailLabel(text: String(localized: "Now"))
                .foregroundStyle(.quietInk)
                .accessibilityHidden(true)
        }
    }
}
