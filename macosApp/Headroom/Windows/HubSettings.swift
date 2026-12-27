import AppKit
import HeadroomKit
import SwiftUI

/// Connecting this Mac to a hub of the user's own, one step at a time, and what became of it.
struct HubSettings: View {
    @Environment(AppModel.self) private var model
    @State private var window: NSWindow?

    var body: some View {
        Form {
            switch model.hubState {
            case let state as HubStateNotConnected: HubStart(notice: state.notice, hub: hub)
            case let state as HubStateConfirm: HubConfirmation(addresses: state.addresses, hub: hub)
            case let state as HubStateContacting: HubSearch(address: state.address, hub: hub)
            case let state as HubStateEnterNumber: HubNumber(state: state, hub: hub)
            case let state as HubStateFailed: HubProblem(address: state.address, reason: state.reason, hub: hub)
            case let state as HubStateConnected: HubConnected(state: state, hub: hub)
            case is HubStateLeaving: Section { WaitingLine(text: "Leaving the hub") }
            default: EmptyView()
            }
        }
        .formStyle(.grouped)
        .fixedSize(horizontal: false, vertical: true)
        .onAppear { hub.check() }
        // The user may come back from the dashboard, or from turning the hub on.
        .onReceive(NotificationCenter.default.publisher(for: NSApplication.didBecomeActiveNotification)) { _ in hub.check() }
        // The hub can go away, or somebody can remove this Mac, while the user looks at this page.
        .task {
            while (try? await Task.sleep(for: .seconds(15))) != nil {
                if isOnScreen { hub.checkQuietly() }
            }
        }
        .background(WindowReader(window: $window))
    }

    /// The Settings window keeps its pages when it closes.
    private var isOnScreen: Bool { window?.occlusionState.contains(.visible) == true }

    private var hub: HeadroomHub { model.openHub() }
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

/// One step: what it is, what to do, and the buttons that lead on.
private struct HubStep<Content: View, Buttons: View>: View {
    let title: LocalizedStringKey
    var detail: LocalizedStringKey?
    var problem: LocalizedStringKey?
    @ViewBuilder let content: Content
    @ViewBuilder let buttons: Buttons

    var body: some View {
        Section {
            VStack(alignment: .leading, spacing: 5) {
                Text(title)
                    .font(.headline)
                    .accessibilityAddTraits(.isHeader)
                if let detail { Text(detail).foregroundStyle(.quietInk) }
                if let problem { ProblemLine(text: problem) }
            }
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 2)
            content
            HStack {
                Spacer()
                buttons
            }
        }
    }
}

private struct ProblemLine: View {
    let text: LocalizedStringKey

    var body: some View {
        Label(text, systemImage: "exclamationmark.triangle.fill")
            .foregroundStyle(.alarmInk)
            .padding(.top, 3)
    }
}

private struct HubStart: View {
    let notice: HubNotice?
    let hub: HeadroomHub
    @State private var link = ""

    var body: some View {
        if notice == .removeindashboard {
            Section {
                Label {
                    Text("This Mac has left the hub, but the hub did not answer. Remove this Mac in the hub's dashboard too.")
                } icon: {
                    Image(systemName: "exclamationmark.triangle")
                }
                .fixedSize(horizontal: false, vertical: true)
            }
        }
        HubStep(
            title: "Connect this Mac to your hub",
            detail: "Headroom Hub is a server that you run yourself, on a computer that is always on. In its dashboard, select Add device. Then open the link on this Mac, or paste it here.",
            problem: notice == .notalink ? "This is not a pairing link. Copy the whole link from the dashboard: it starts with headroom://hub." : nil
        ) {
            TextField("Pairing link", text: $link, prompt: Text(verbatim: "headroom://hub?…"))
                .onSubmit(connect)
        } buttons: {
            Button("Connect", action: connect)
                .keyboardShortcut(.defaultAction)
                .disabled(isEmpty)
        }
    }

    private var isEmpty: Bool { link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty }

    private func connect() {
        if !isEmpty { hub.open(link: link) }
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
            detail: "Continue only if you got the link from your own hub. Headroom has not contacted it yet."
        ) {
            LabeledContent("Address") {
                VStack(alignment: .trailing) {
                    ForEach(addresses, id: \.self) { Text(verbatim: $0).textSelection(.enabled) }
                }
            }
            TextField("Name of this Mac", text: Binding { typedName ?? macName } set: { typedName = $0 })
                .onSubmit(connect)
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
            detail: "Your hub's dashboard now shows six digits for “\(state.deviceName)”. Use only the number that you see there yourself, never one that somebody sends you.",
            problem: problem
        ) {
            TextField("Number", text: $number, prompt: Text(verbatim: "000 000"))
                .font(.title2.monospacedDigit())
                .focused($isFocused)
                .onSubmit(send)
        } buttons: {
            if state.isChecking { WaitingLine(text: "Asking the hub") }
            Button("Cancel", role: .cancel, action: hub.cancel)
                .keyboardShortcut(.cancelAction)
            Button("Connect", action: send)
                .keyboardShortcut(.defaultAction)
                .disabled(!isComplete || state.isChecking)
        }
        .onAppear { isFocused = true }
        .onChange(of: state.problem) {
            // Without an answer the number can still be right, so it stays.
            if state.problem == .wrong || state.problem == .wrongwithonetryleft { number = "" }
            isFocused = true
        }
    }

    private var problem: LocalizedStringKey? {
        switch state.problem {
        case .wrong: "This is not the number in the dashboard. Look again and type it once more."
        case .wrongwithonetryleft: "This is not the number in the dashboard. You can try one more time."
        case .noanswer: "The hub did not answer. Check that it is on, then select Connect again."
        default: nil
        }
    }

    private var isComplete: Bool { number.filter(\.isNumber).count == Int(hub.numberDigits) }

    private func send() {
        if isComplete, !state.isChecking { hub.enter(number: number) }
    }
}

private struct HubProblem: View {
    let address: String
    let reason: HubFailure
    let hub: HeadroomHub

    var body: some View {
        let text = HubTexts.failure(reason, address: address)
        HubStep(title: text.title, detail: text.detail) {} buttons: {
            if reason.canTryAgain {
                Button("Use Another Link", action: hub.cancel)
                Button("Try Again", action: hub.tryAgain)
                    .keyboardShortcut(.defaultAction)
            } else {
                Button("Use a New Link", action: hub.cancel)
                    .keyboardShortcut(.defaultAction)
            }
        }
    }
}

private struct HubConnected: View {
    let state: HubStateConnected
    let hub: HeadroomHub
    @State private var asksToLeave = false

    var body: some View {
        Section {
            LabeledContent {
                Button("Check Now", action: hub.check)
                    .disabled(state.isChecking)
            } label: {
                Label {
                    VStack(alignment: .leading, spacing: 2) {
                        Text(HubTexts.status(state.health))
                        if let detail = HubTexts.advice(state.health) {
                            Text(detail).font(.callout).foregroundStyle(.quietInk)
                        }
                    }
                    .fixedSize(horizontal: false, vertical: true)
                } icon: {
                    icon
                }
            }
            LabeledContent("Address") { Text(verbatim: state.address).textSelection(.enabled) }
            LabeledContent("Version") { Text(verbatim: state.version) }
        } footer: {
            VStack(alignment: .leading, spacing: 6) {
                if state.notice == .alreadyconnected {
                    ProblemLine(text: "This Mac has a hub already. Leave it before you use another link.")
                }
                if state.notice == .couldnotforget {
                    ProblemLine(text: "Headroom could not remove the hub from the Keychain. Unlock your Keychain and leave again.")
                }
                Text("This version of the hub cannot have accounts yet. Headroom goes on using the accounts on this Mac.")
                    .foregroundStyle(.quietInk)
            }
            .font(.callout)
            .fixedSize(horizontal: false, vertical: true)
            .frame(maxWidth: .infinity, alignment: .leading)
        }
        if state.health.needsNewLink {
            HubStart(notice: nil, hub: hub)
        }
        Section {
            LabeledContent("Stop using the hub on this Mac") {
                Button("Leave Hub…", role: .destructive) { asksToLeave = true }
            }
        }
        .confirmationDialog("Leave the hub?", isPresented: $asksToLeave) {
            Button("Leave Hub", role: .destructive, action: hub.leave)
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("To use the hub again, you must connect this Mac again.")
        }
    }

    @ViewBuilder
    private var icon: some View {
        if state.isChecking || state.health == .unknown {
            ProgressView().controlSize(.small)
        } else if state.health == .fine {
            Image(systemName: "checkmark.circle.fill").foregroundStyle(.green)
        } else {
            Image(systemName: "exclamationmark.triangle.fill").foregroundStyle(.alarmInk)
        }
    }
}

/// What Headroom says about a hub that does not do what the user expects.
enum HubTexts {
    static func failure(_ reason: HubFailure, address: String) -> (title: LocalizedStringKey, detail: LocalizedStringKey) {
        switch reason {
        case .othercertificate:
            ("This may not be your hub",
             "\(address) shows another certificate than the link says. If you have set up the hub again, make a new link. If not, something on the network may be pretending to be your hub.")
        case .otherhub:
            ("This is not the hub from the link", "Something else answers at \(address). Check that the hub runs there, or make a new link in its dashboard.")
        case .hubtooold:
            ("Your hub is too old", "This version of Headroom needs a newer hub. Update the hub, then try again.")
        case .apptooold:
            ("Headroom is too old for this hub", "Update Headroom on this Mac, then try again.")
        case .linkunknown:
            ("The hub does not know this link", "Links stop working when the hub restarts. Select Add device in the dashboard to make a new one.")
        case .linkexpired:
            ("This link is too old", "A link works for 10 minutes. Select Add device in the dashboard to make a new one.")
        case .linkused:
            ("This link was used already", "Each link works once. If you did not use it, another app did. It cannot connect without the number. Select Refuse in the dashboard, then make a new link.")
        case .wrongnumber:
            ("The number was wrong three times", "To be safe, Headroom stopped. Make a new link in the dashboard and use the number that it shows.")
        case .refused:
            ("The hub did not add this Mac", "Somebody refused this Mac in the dashboard. If that was a mistake, make a new link there.")
        case .toolate:
            ("The number came too late", "The hub waits for 10 minutes. Make a new link in the dashboard to start again.")
        case .couldnotsave:
            ("Headroom could not save the connection", "Your Keychain did not accept it. Unlock the Keychain, then make a new link in the dashboard.")
        default:
            ("The hub does not answer",
             "Headroom tried \(address). Check that the hub is on, that this Mac is in the same network, and that no firewall blocks it. In System Settings, Headroom must be on under Privacy & Security, Local Network.")
        }
    }

    static func status(_ health: HubHealth) -> LocalizedStringKey {
        switch health {
        case .fine: "Connected"
        case .othercertificate: "This may not be your hub"
        case .otherhub: "Another hub answers"
        case .hubtooold: "Your hub is too old"
        case .apptooold: "Headroom is too old for this hub"
        case .removed: "This Mac was removed from the hub"
        case .unreachable: "The hub does not answer"
        default: "Asking the hub"
        }
    }

    static func advice(_ health: HubHealth) -> LocalizedStringKey? {
        switch health {
        case .othercertificate: "Its certificate has changed. If you have set up the hub again, connect with a new link. If not, something may be pretending to be your hub."
        case .otherhub: "Connect with a new link if you have set up the hub again."
        case .hubtooold: "Update the hub."
        case .apptooold: "Update Headroom on this Mac."
        case .removed: "Connect with a new link to use it again."
        case .unreachable: "Check that it is on, that this Mac is in the same network, and that no firewall blocks it."
        default: nil
        }
    }
}
