import AppKit
import HeadroomKit
import SwiftUI

/// Connecting this Mac to a hub of the user's own, one step at a time, and what became of it.
struct HubSettings: View {
    var updates: Updates?
    @Environment(AppModel.self) private var model
    @State private var window: NSWindow?

    var body: some View {
        Form {
            if let move = model.hubMove { HubMoveStatus(move: move) }
            // Until the hub has the accounts, there is nothing else to do here.
            if model.hubMove?.isUnderway != true { connection }
        }
        .formStyle(.grouped)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear { hub.check(quietly: true) }
        // The user may come back from the dashboard, or from turning the hub on.
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)) { _ in hub.check(quietly: true) }
        // The hub can go away, or somebody can remove this Mac, while the user looks at this page.
        .task {
            while (try? await Task.sleep(for: .seconds(15))) != nil {
                if isOnScreen { hub.check(quietly: true) }
            }
        }
        .background(WindowReader(window: $window))
    }

    @ViewBuilder
    private var connection: some View {
        switch model.hubState {
        case let state as HubStateNotConnected: HubStart(notice: state.notice, address: state.address, hub: hub)
        case let state as HubStateConfirm: HubConfirmation(addresses: state.addresses, hub: hub)
        case let state as HubStateContacting: HubSearch(address: state.address, hub: hub)
        case let state as HubStateEnterNumber: HubNumber(state: state, hub: hub)
        case let state as HubStateFailed: HubProblem(state: state, hub: hub, updates: updates)
        case let state as HubStateConnected: HubConnected(state: state, hub: hub, updates: updates)
        case is HubStateLeaving: Section { WaitingLine(text: "Leaving the hub") }
        default: EmptyView()
        }
    }

    /// The Settings window keeps its pages when it closes.
    private var isOnScreen: Bool { window?.occlusionState.contains(.visible) == true }

    private var hub: HeadroomHub { model.headroom.hub }
}

/// Tells a view which window it is in.
private struct WindowReader: NSViewRepresentable {
    @Binding var window: NSWindow?

    func makeNSView(context _: Context) -> ReaderView {
        let view = ReaderView()
        view.onMove = { window = $0 }
        return view
    }

    func updateNSView(_: ReaderView, context _: Context) {}

    final class ReaderView: NSView {
        var onMove: (NSWindow?) -> Void = { _ in }

        override func viewDidMoveToWindow() {
            super.viewDidMoveToWindow()
            let window = window
            // Not during the update of the view that this changes.
            Task { @MainActor in onMove(window) }
        }
    }
}

/// One step: what it is, what to do, and at the bottom the buttons that lead on. All steps are at least
/// as tall as the short ones, so the buttons stay where they are from one to the next.
struct HubStep<Content: View, Buttons: View>: View {
    let title: LocalizedStringKey
    let detail: LocalizedStringKey
    @ViewBuilder let content: Content
    @ViewBuilder let buttons: Buttons

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: 14) {
                VStack(alignment: .leading, spacing: 5) {
                    Text(title)
                        .font(.headline)
                        .accessibilityAddTraits(.isHeader)
                    Text(detail).foregroundStyle(.quietInk)
                }
                .fixedSize(horizontal: false, vertical: true)
                content
                Spacer(minLength: 0)
                HStack { buttons }
                    .frame(maxWidth: .infinity, alignment: .trailing)
            }
            .frame(maxWidth: .infinity, minHeight: 176, alignment: .topLeading)
            .padding(.vertical, 4)
        }
    }
}

/// A field that looks like one, with its name above it and what is wrong below it.
private struct HubField<Field: View>: View {
    let title: LocalizedStringKey
    var problem: LocalizedStringKey?
    @ViewBuilder let field: Field

    var body: some View {
        VStack(alignment: .leading, spacing: 5) {
            Text(title).accessibilityHidden(true)
            field
                .labelsHidden()
                .textFieldStyle(.roundedBorder)
            if let problem {
                Label(problem, systemImage: "exclamationmark.triangle.fill")
                    .font(.callout)
                    .foregroundStyle(.alarmInk)
                    .fixedSize(horizontal: false, vertical: true)
            }
        }
    }
}

private struct HubStart: View {
    var notice: HubNotice?
    /// Of the hub that the notice is about.
    var address: String?
    let hub: HeadroomHub
    /// Nil when there is nothing to go back to.
    var onCancel: (() -> Void)?
    @State private var link = ""
    @State private var isWrong = false
    @State private var explains = false

    var body: some View {
        if notice == .removeindashboard {
            HubCard(trouble: HubTrouble(
                tone: .caution, title: "The hub still lists this Mac",
                detail: "This Mac has left, but the hub did not answer. Remove this Mac in the hub's dashboard too.",
                main: .openDashboard
            ), address: address) { _ in }
        }
        HubStep(
            title: "Connect this Mac to your hub",
            detail: "In your hub's dashboard, select Add device. Then select Open in Headroom, or paste the link here."
        ) {
            HubField(title: "Pairing link", problem: problem) {
                HStack {
                    TextField("Pairing link", text: $link, prompt: Text(verbatim: "headroom://hub?…"))
                        .onSubmit(connect)
                    PasteButton(payloadType: String.self) { texts in
                        link = texts.first ?? ""
                        connect()
                    }
                }
            }
        } buttons: {
            Button("What is Headroom Hub?") { explains = true }
                .buttonStyle(.link)
                .popover(isPresented: $explains, arrowEdge: .bottom) {
                    Text("Headroom Hub is a server that you run yourself, on a computer that is always on. It is made to look after your accounts for all your devices.")
                        .frame(width: 260, alignment: .leading)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding()
                }
            Spacer()
            if let onCancel {
                Button("Cancel", role: .cancel, action: onCancel)
                    .keyboardShortcut(.cancelAction)
            }
        }
        .onAppear { isWrong = notice == .notalink }
        .onChange(of: notice) { isWrong = notice == .notalink }
        .onChange(of: link) {
            isWrong = false
            // A whole link leaves nothing to decide. The next step asks before it contacts the hub.
            if hub.isPairingLink(text: link) { hub.open(link: link) }
        }
    }

    private var problem: LocalizedStringKey? {
        isWrong ? "This is not a pairing link. Copy the whole link from the dashboard: it starts with headroom://hub." : nil
    }

    private func connect() {
        if link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return }
        if hub.isPairingLink(text: link) { hub.open(link: link) } else { isWrong = true }
    }
}

private struct HubConfirmation: View {
    let addresses: [String]
    let hub: HeadroomHub
    @Environment(\.macName) private var macName
    /// Nil until the user types.
    @State private var typedName: String?

    var body: some View {
        HubStep(
            title: "Connect to this hub?",
            detail: "Continue only if you got the link from your own hub. Headroom then shows the accounts of the hub. The accounts on this Mac wait until you move them to the hub or leave it."
        ) {
            LabeledContent("Address") {
                VStack(alignment: .trailing) {
                    ForEach(addresses, id: \.self) { Text(verbatim: $0).textSelection(.enabled) }
                }
            }
            HubField(title: "Name of this Mac") {
                TextField("Name of this Mac", text: Binding { typedName ?? macName } set: { typedName = $0 })
                    .onSubmit(connect)
            }
        } buttons: {
            Button("Cancel", role: .cancel, action: hub.cancel)
                .keyboardShortcut(.cancelAction)
            Button("Connect", action: connect)
                .keyboardShortcut(.defaultAction)
        }
    }

    private func connect() { hub.confirm(deviceName: typedName ?? macName) }
}

private struct HubSearch: View {
    let address: String
    let hub: HeadroomHub

    var body: some View {
        HubStep(title: "Looking for your hub", detail: "If macOS asks about devices on your local network, choose Allow.") {
            WaitingLine(text: "Asking \(address)")
        } buttons: {
            Button("Cancel", role: .cancel, action: hub.cancel)
                .keyboardShortcut(.cancelAction)
        }
    }
}

private struct HubNumber: View {
    let state: HubStateEnterNumber
    let hub: HeadroomHub
    @State private var number = ""
    @FocusState private var isFocused: Bool

    var body: some View {
        HubStep(
            title: "Type the number from the dashboard",
            detail: "Your hub's dashboard now shows six digits for “\(state.deviceName)”. Use only the number that you see there yourself, never one that somebody sends you."
        ) {
            HubField(title: "Number", problem: problem) {
                HStack(spacing: 12) {
                    TextField("Number", text: $number, prompt: Text(verbatim: "000 000"))
                        .font(.title2.monospaced())
                        .frame(width: 130)
                        .focused($isFocused)
                        .onSubmit(send)
                    if state.isChecking { WaitingLine(text: "Asking the hub") }
                }
            }
        } buttons: {
            HubTimeLeft(end: Date(epochSeconds: state.endsAt))
            Spacer()
            Button("Cancel", role: .cancel, action: hub.cancel)
                .keyboardShortcut(.cancelAction)
            // The sixth digit sends the number. Only without an answer must the same one go again.
            if state.problem == .noanswer {
                Button("Try Again", action: send)
                    .keyboardShortcut(.defaultAction)
                    .disabled(!isComplete)
            }
        }
        .onAppear { isFocused = true }
        .onChange(of: number) { old, new in
            number = HubDigits.shown(new, count: count)
            if isComplete, HubDigits.only(old) != HubDigits.only(number) { send() }
        }
        .onChange(of: state.isChecking) {
            guard !state.isChecking else { return }
            // Without an answer the number can still be right, so it stays.
            if state.problem == .wrong || state.problem == .wrongwithonetryleft { number = "" }
            isFocused = true
        }
    }

    private var problem: LocalizedStringKey? {
        switch state.problem {
        case .wrong: "This is not the number in the dashboard. Look again and type it once more."
        case .wrongwithonetryleft: "This is not the number in the dashboard. You can try one more time."
        case .noanswer: "The hub did not answer. Check that it is on, then try again."
        default: nil
        }
    }

    private var count: Int { Int(hub.numberDigits) }

    private var isComplete: Bool { HubDigits.only(number).count == count }

    private func send() {
        if isComplete, !state.isChecking { hub.enter(number: number) }
    }
}

/// The number as the dashboard shows it, in two groups.
enum HubDigits {
    static func only(_ text: String) -> String { text.filter { $0.isASCII && $0.isNumber } }

    static func shown(_ text: String, count: Int) -> String {
        let digits = String(only(text).prefix(count))
        let half = count / 2
        return digits.count > half ? "\(digits.prefix(half)) \(digits.dropFirst(half))" : digits
    }
}

/// How long the hub still waits. The last minute counts in seconds.
private struct HubTimeLeft: View {
    let end: Date

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            let seconds = max(Int(end.timeIntervalSince(context.date).rounded(.up)), 0)
            Text(HubTexts.left(seconds: seconds))
                .monospacedDigit()
                .foregroundStyle(seconds <= 60 ? AnyShapeStyle(.alarmInk) : AnyShapeStyle(.quietInk))
        }
        .font(.callout)
    }
}

private struct HubProblem: View {
    let state: HubStateFailed
    let hub: HeadroomHub
    let updates: Updates?
    @State private var obstacle: HubObstacle?
    @Environment(\.looksAtNetwork) private var looksAtNetwork

    var body: some View {
        HubCard(
            trouble: .failure(state.reason, hubVersion: state.hubVersion, obstacle: obstacle, canUpdate: updates != nil),
            address: state.address
        ) { action in
            switch action {
            case .tryAgain: hub.tryAgain()
            case .update: updates?.check()
            default: hub.cancel()
            }
        }
        .task {
            if state.reason == .unreachable, looksAtNetwork { obstacle = await HubObstacle.find(to: state.address) }
        }
    }
}

private struct HubConnected: View {
    let state: HubStateConnected
    let hub: HeadroomHub
    let updates: Updates?
    @State private var asksToLeave = false
    @State private var takesLink = false
    @State private var isMoving = false
    @Environment(AppModel.self) private var model
    @State private var obstacle: HubObstacle?
    @Environment(\.openURL) private var openURL
    @Environment(\.looksAtNetwork) private var looksAtNetwork

    var body: some View {
        Group {
            if takesLink {
                HubStart(hub: hub) { takesLink = false }
            } else if isMoving, let move = model.hubMove, move.canStart {
                HubMoveChoice(accounts: move.waiting) { isMoving = false }
            } else if let trouble, !state.isBusyUpdating {
                HubCard(trouble: trouble, address: state.address, isBusy: state.isChecking, action: act)
                // The card has the button to try again, but it cannot say why the last try failed.
                if state.health == .hubtooold, case .failed = HubUpdateStage(state) {
                    HubUpdateSection(state: state, offersRetry: false, onUpdate: hub.startUpdate)
                }
            } else {
                overview
            }
        }
        .confirmationDialog("Leave the hub?", isPresented: $asksToLeave) {
            Button("Leave Hub", role: .destructive, action: hub.leave)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text(waiting.isEmpty
                ? "No accounts are left on this Mac, so you must sign in to them again. To use the hub again, you must connect this Mac again."
                : "Headroom then shows the accounts on this Mac again. To use the hub again, you must connect this Mac again.")
        }
        // Also after a check with the same result: the user may have removed the obstacle, and the hub may still be off.
        .task(id: [state.health, state.checkedAt] as [NSObject?]) {
            guard state.health == .unreachable, looksAtNetwork else { return obstacle = nil }
            let found = await HubObstacle.find(to: state.address)
            if !Task.isCancelled { obstacle = found }
        }
        if state.notice == .alreadyconnected {
            warning("This Mac has a hub already. Leave it before you use another link.")
        }
        if state.notice == .updatedidnotbegin {
            warning("The hub did not say that it began the update. Try again.")
        }
        if state.notice == .couldnotforget {
            warning("Headroom could not remove the hub from the Keychain. Unlock your Keychain and leave again.")
        }
    }

    private var waiting: [WaitingAccountUi] { model.hubMove?.waiting ?? [] }

    private var trouble: HubTrouble? {
        .health(state.health, hubVersion: state.version, obstacle: obstacle, canUpdate: updates != nil,
                newVersion: HubUpdateStage(state).offered)
    }

    private func warning(_ text: LocalizedStringKey) -> some View {
        Label(text, systemImage: "exclamationmark.triangle.fill")
            .foregroundStyle(.alarmInk)
            .fixedSize(horizontal: false, vertical: true)
    }

    private var status: LocalizedStringKey {
        if state.isBusyUpdating { return "Updating" }
        return state.health == .fine ? "Connected" : "Asking the hub"
    }

    private func act(_ action: HubAction) {
        switch action {
        case .tryAgain: hub.check(quietly: false)
        case .newLink: takesLink = true
        case .leave: asksToLeave = true
        // The hub has forgotten this Mac already, so there is nothing to lose.
        case .forget: hub.leave()
        case .update: updates?.check()
        case .updateHub: hub.startUpdate()
        default: break
        }
    }

    @ViewBuilder
    private var overview: some View {
        if !model.uncheckedAccounts.isEmpty { HubResetsCheck(accounts: model.uncheckedAccounts) }
        Section {
            LabeledContent {
                Button { hub.check(quietly: false) } label: {
                    ZStack {
                        Image(systemName: "arrow.clockwise").opacity(state.isChecking ? 0 : 1)
                        if state.isChecking { ProgressView().controlSize(.small) }
                    }
                    .frame(width: 22, height: 22)
                    .contentShape(.rect)
                }
                .buttonStyle(.borderless)
                .disabled(state.isChecking)
                .help("Check now")
                .accessibilityLabel("Check now")
            } label: {
                Label {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(status)
                        TimelineView(.periodic(from: .now, by: 15)) { context in
                            Text(HubTexts.checked(state.checkedAt.map { Date(epochSeconds: $0.int64Value) }, now: max(context.date, .now)))
                                .font(.callout)
                                .foregroundStyle(.quietInk)
                        }
                    }
                } icon: {
                    Image(systemName: state.health == .fine ? "checkmark.circle.fill" : "circle.dotted")
                        .foregroundStyle(state.health == .fine ? AnyShapeStyle(.green) : AnyShapeStyle(.quietInk))
                }
            }
            LabeledContent("Address") { Text(verbatim: state.address).textSelection(.enabled) }
            LabeledContent("Version") { Text(verbatim: state.version) }
        } footer: {
            Text("Headroom shows the accounts of your hub.")
                .font(.callout)
                .foregroundStyle(.quietInk)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        HubUpdateSection(state: state, onUpdate: hub.startUpdate)
        if let move = model.hubMove, !move.waiting.isEmpty {
            HubWaitingAccounts(move: move) { isMoving = true }
        }
        Section {
            HStack {
                if let url = HubTexts.dashboard(state.address) {
                    Button("Open Dashboard") { openURL(url) }
                }
                Spacer()
                Button("Leave Hub…", role: .destructive) { asksToLeave = true }
            }
        }
    }
}
