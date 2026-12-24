import HeadroomKit
import SwiftUI

/// The week ahead, with every reset on it. Dragging along it shows the accounts as they would be
/// at that moment; letting go brings back now. The resets are magnetic, as they are the moments
/// worth looking at.
struct TimeRail: View {
    let horizon: HorizonUi
    @Environment(PanelState.self) private var state
    @Environment(\.calm) private var calm
    @Environment(\.colorScheme) private var colorScheme
    @AppStorage("railUsed") private var wasUsed = false
    @State private var width: CGFloat = PanelController.cardWidth - 2 * PanelCard.margin
    /// Where the pointer is while it only looks.
    @State private var pointer: Double?
    @State private var labelWidth = 60.0

    /// How close the pointer gets to a reset, from the left and from the right, before it snaps to it.
    private static let reach = (before: 2.0, after: 6.0)
    private static let bead = 18.0
    static let lane = 20.0
    private static let labels = 16.0
    private static let maxLanes = 3

    var body: some View {
        let beads = beads
        let lanes = (beads.map(\.spot.lane).max() ?? 0) + 1
        let line = Double(lanes) * Self.lane - Self.lane / 2 + 2
        ZStack(alignment: .topLeading) {
            track(line: line)
            days(line: line)
            ForEach(sessions, id: \.self) { event in
                Circle()
                    .fill(.secondary)
                    .frame(width: 5, height: 5)
                    .help(event.tooltip)
                    .position(x: x(event.date), y: line)
            }
            ForEach(beads) { bead in
                BeadView(event: bead.event, isPassed: isPassed(bead.event.date), isDimmed: isDimmed(bead.event),
                         isPointedOut: isPointedOut(bead.event), size: Self.bead)
                    .position(x: bead.spot.x, y: line - Double(bead.spot.lane) * Self.lane)
            }
            Cursor(isMoving: state.ahead != nil, isHovered: pointer != nil, snapped: snappedLane)
                .position(x: x(state.ahead ?? scale.start), y: line)
                .animation(state.barAnimation(calm: calm), value: state.ahead)
            momentLabel(line: line)
        }
        .frame(height: line + 8 + Self.labels, alignment: .topLeading)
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
        .pointerStyle(state.ahead == nil ? .grabIdle : .grabActive)
        .accessibilityRepresentation {
            Slider(value: position) { Text("Look ahead") }
                .accessibilityLabel("Look ahead")
                .accessibilityValue(spoken)
                .accessibilityHint("Shows your limits at a later moment, at this pace")
                .accessibilityAdjustableAction { state.stepRail(forward: $0 == .increment) }
        }
    }

    /// Where on the rail the panel is, from 0 to 1.
    private var position: Binding<Double> {
        Binding { scale.fraction(of: state.ahead ?? scale.start) } set: { state.lookAhead(to: $0 > 0 ? scale.date(at: $0) : nil) }
    }

    // MARK: Geometry

    private var scale: RailScale {
        RailScale(start: Date(epochSeconds: horizon.nowEpochSeconds), end: Date(epochSeconds: horizon.endEpochSeconds))
    }

    private var inset: Double { Self.bead / 2 }

    private func x(_ date: Date) -> Double { inset + scale.fraction(of: date) * (width - 2 * inset) }

    private func date(at x: Double) -> Date { scale.date(at: (x - inset) / max(width - 2 * inset, 1)) }

    private struct Bead: Identifiable {
        let event: RailEventUi
        let spot: RailLayout.Spot
        var id: RailEventUi { event }
    }

    private var beads: [Bead] {
        let events = resets
        let spots = RailLayout.spots(xs: events.map { x($0.date) }, width: Self.bead + 1, lanes: Self.maxLanes)
        return zip(events, spots).map(Bead.init)
    }

    private var resets: [RailEventUi] { horizon.events.filter { !$0.sessionOnly } }

    /// A session comes back in hours, so it is a dot and not a bead.
    private var sessions: [RailEventUi] { horizon.events.filter(\.sessionOnly) }

    // MARK: Parts

    private func track(line: Double) -> some View {
        ZStack(alignment: .leading) {
            Capsule().fill(.primary.opacity(LevelBar.trackOpacity(colorScheme)))
            Capsule().fill(.primary)
                .frame(width: max(x(state.ahead ?? scale.start) - inset, 0))
                .animation(state.barAnimation(calm: calm), value: state.ahead)
        }
        .frame(width: max(width - 2 * inset, 0), height: 3)
        .position(x: width / 2, y: line)
    }

    private func days(line: Double) -> some View {
        ForEach(shownDays, id: \.self) { day in
            VStack(spacing: 3) {
                Capsule().fill(.primary.opacity(0.25)).frame(width: 1, height: 5)
                Text(day.formatted(.dateTime.weekday(.abbreviated)))
                    .font(.system(size: 10, weight: .medium))
                    .foregroundStyle(.secondary)
                    .fixedSize()
            }
            .position(x: x(day), y: line + 12)
            .opacity(dayOpacity(day))
            .animation(Motion.swap, value: state.ahead == nil)
        }
        .accessibilityHidden(true)
    }

    /// The label takes the place of the days under it.
    private func dayOpacity(_ day: Date) -> Double {
        if abs(x(day) - labelX) < labelWidth / 2 + 14 { return 0 }
        return state.ahead == nil ? 1 : 0.5
    }

    /// The days whose names have room, from the end, where they are closest together.
    private var shownDays: [Date] {
        scale.days().reduce(into: []) { days, day in
            let last = days.last.map(x) ?? inset
            if x(day) - last >= 25, x(day) <= width - 12 { days.append(day) }
        }
    }

    private var labelX: Double {
        let place = x(state.ahead ?? preview ?? scale.start)
        return min(max(place, labelWidth / 2), width - labelWidth / 2)
    }

    /// What the rail says under the cursor: the moment it is at, the one the pointer is over, or
    /// what the rail is for.
    private func momentLabel(line: Double) -> some View {
        Text(label)
            .font(.system(size: 10, weight: state.ahead == nil ? .medium : .semibold).monospacedDigit())
            .foregroundStyle(state.ahead == nil ? .secondary : .primary)
            .fixedSize()
            .onGeometryChange(for: CGFloat.self, of: \.size.width) { labelWidth = $0 }
            .position(x: labelX, y: line + 15)
    }

    private var label: String {
        if let ahead = state.ahead {
            let moment = Words.moment(ahead, now: scale.start).sentenceStart
            guard let event = resets.first(where: { $0.date == ahead }) else { return moment }
            return String(localized: "\(moment) · \(event.accountTitle) resets")
        }
        if let preview { return Words.moment(preview, now: scale.start).sentenceStart }
        return wasUsed ? String(localized: "Now") : String(localized: "Drag to look ahead")
    }

    /// The moment under a pointer that is not dragging. At the cursor itself it is just now.
    private var preview: Date? {
        guard state.ahead == nil, let pointer, pointer > x(scale.start) + Self.bead else { return nil }
        return moment(at: pointer)
    }

    // MARK: Moving

    private var drag: some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { value in
                let new = moment(at: value.location.x)
                guard new != state.ahead else { return }
                // Now itself is not a look ahead.
                let crossed = state.lookAhead(to: new.timeIntervalSince(scale.start) < 60 ? nil : new)
                if crossed > 0 { NSHapticFeedbackManager.defaultPerformer.perform(.alignment, performanceTime: .now) }
            }
            .onEnded { value in
                state.lookAhead(to: nil)
                // A stray click does not count as knowing what the rail does.
                if abs(value.translation.width) > 24 { wasUsed = true }
            }
    }

    /// The moment at a place on the rail, or the reset next to it.
    private func moment(at place: Double) -> Date {
        let resets = resets.map(\.date)
        return RailLayout.magnet(place, xs: resets.map(x), before: Self.reach.before, after: Self.reach.after).map { resets[$0] } ?? date(at: place)
    }

    /// The lane of the bead that the cursor is on.
    private var snappedLane: Int? { beads.first { $0.event.date == state.ahead }?.spot.lane }

    private func isPassed(_ date: Date) -> Bool { state.ahead.map { $0 >= date } ?? false }

    /// With a row open, only the resets of the open rows stay lit.
    private func isDimmed(_ event: RailEventUi) -> Bool {
        state.ahead == nil && !state.expandedIds.isEmpty && !state.isExpanded(event.accountId) && !isPointedOut(event)
    }

    /// The pointer rests on the account's row.
    private func isPointedOut(_ event: RailEventUi) -> Bool { state.ahead == nil && state.hoveredId == event.accountId }

    private var spoken: Text {
        guard state.ahead != nil else { return Text("Now") }
        let headline = state.headline(now: .now)
        return Text(verbatim: "\(headline.detail). \(headline.sentence)")
    }
}

extension RailEventUi {
    var date: Date { Date(epochSeconds: atEpochSeconds) }

    var tooltip: String {
        "\(accountTitle) · \(windowLabels.formatted(.list(type: .and)))\n\(Formats.long(date))"
    }
}

/// A reset on the rail: the provider's logo in its colour. It pales when the cursor has passed it.
private struct BeadView: View {
    let event: RailEventUi
    let isPassed: Bool
    let isDimmed: Bool
    let isPointedOut: Bool
    let size: Double
    @Environment(AppModel.self) private var model
    @Environment(PanelState.self) private var state
    @Environment(\.colorScheme) private var colorScheme
    @Environment(\.calm) private var calm

    var body: some View {
        let colors = ProviderColors(providerId: event.providerId, colorScheme: colorScheme)
        Circle()
            .fill(isPassed ? colors.container : colors.accent)
            .overlay {
                if let provider = model.provider(id: event.providerId) {
                    ProviderLogo(provider: provider)
                        .fill(isPassed ? colors.onContainer : colors.container)
                        .padding(size * 0.2)
                }
            }
            .frame(width: size, height: size)
            .scaleEffect(isPointedOut && !calm ? 1.14 : 1)
            .opacity(isDimmed ? 0.45 : 1)
            .animation(Motion.press, value: isPassed)
            .animation(Motion.press, value: isDimmed)
            .animation(Motion.press, value: isPointedOut)
            .help(event.tooltip)
            // The row and its resets point at each other.
            .onHover { inside in
                if inside {
                    state.hoveredId = event.accountId
                } else if state.hoveredId == event.accountId {
                    state.hoveredId = nil
                }
            }
    }
}

/// Where on the rail the panel is. On a reset the knob opens into a ring around it.
private struct Cursor: View {
    let isMoving: Bool
    let isHovered: Bool
    /// The lane of the bead it is on, if any.
    let snapped: Int?
    @Environment(\.calm) private var calm

    var body: some View {
        let isRing = snapped != nil
        Circle()
            .fill(.background)
            .opacity(isRing ? 0 : 1)
            .overlay { Circle().strokeBorder(.primary, lineWidth: isRing ? 2 : 3) }
            .frame(width: isRing ? 24 : 13, height: isRing ? 24 : 13)
            .scaleEffect(!isRing && (isMoving || isHovered) ? 1.15 : 1)
            .shadow(color: .black.opacity(isRing ? 0 : 0.2), radius: 1.5, y: 0.5)
            .offset(y: -Double(snapped ?? 0) * TimeRail.lane)
            .animation(Motion.press.unless(calm), value: snapped)
            .animation(Motion.press, value: isMoving)
            .animation(Motion.press, value: isHovered)
            .allowsHitTesting(false)
    }
}
