import HeadroomKit
import SwiftUI

/// The user agrees before Headroom contacts anything.
struct HubConfirmation: View {
    let addresses: [String]
    let hub: HeadroomHub
    @State private var name = UIDevice.current.name

    var body: some View {
        Section {
            HubStepTitle(
                title: "Connect to this hub?",
                detail: "Continue only if you got the code or the link from your own hub. Headroom then shows the accounts of the hub. The accounts on this device wait until you move them to the hub or leave it."
            )
            LabeledContent("Address") {
                VStack(alignment: .trailing) {
                    ForEach(addresses, id: \.self) { Text(verbatim: $0).textSelection(.enabled) }
                }
            }
        }
        Section("Name of this device") {
            TextField("Name of this device", text: $name)
                .submitLabel(.go)
                .onSubmit(connect)
        }
        Section {
            Button("Connect", action: connect)
            Button("Cancel", role: .cancel, action: hub.cancel)
        }
    }

    private func connect() { hub.confirm(deviceName: name) }
}

struct HubSearch: View {
    let address: String
    let hub: HeadroomHub

    var body: some View {
        Section {
            HubStepTitle(title: "Looking for your hub", detail: "If iOS asks about devices on your local network, tap Allow.")
            HubWaitingLine(text: "Asking \(address)")
        }
        Section { Button("Cancel", role: .cancel, action: hub.cancel) }
    }
}

struct HubNumber: View {
    let state: HubStateEnterNumber
    let hub: HeadroomHub
    @State private var number = ""
    @FocusState private var isFocused: Bool

    var body: some View {
        Section {
            HubStepTitle(
                title: "Type the number from the dashboard",
                detail: "Your hub's dashboard now shows six digits for “\(state.deviceName)”. Use only the number that you see there yourself, never one that somebody sends you."
            )
            TextField("Number", text: $number, prompt: Text(verbatim: "000000"))
                .accessibilityLabel("Number")
                .font(.title.monospaced())
                .keyboardType(.numberPad)
                .focused($isFocused)
                .onAppear { isFocused = true }
                .onChange(of: number) { old, new in
                    let kept = HubDigits.kept(new, count: count)
                    if kept != new { number = kept }
                    if isComplete, HubDigits.only(old) != HubDigits.only(kept) { send() }
                }
                .onChange(of: state.isChecking) {
                    guard !state.isChecking else { return }
                    // Without an answer the number can still be right, so it stays.
                    if state.problem == .wrong || state.problem == .wrongwithonetryleft { number = "" }
                    isFocused = true
                }
            if state.isChecking {
                HubWaitingLine(text: "Asking the hub")
            } else if let problem {
                HubWarning(text: problem)
            }
        } footer: {
            HubTimeLeft(end: Date(epochSeconds: state.endsAt))
        }
        Section {
            // The sixth digit sends the number. Only without an answer must the same one go again.
            if state.problem == .noanswer {
                Button("Try again", action: send).disabled(!isComplete || state.isChecking)
            }
            Button("Cancel", role: .cancel, action: hub.cancel)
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

/// How long the hub still waits. The last minute counts in seconds.
private struct HubTimeLeft: View {
    let end: Date

    var body: some View {
        TimelineView(.periodic(from: .now, by: 1)) { context in
            let seconds = max(Int(end.timeIntervalSince(context.date).rounded(.up)), 0)
            Text(HubTexts.left(seconds: seconds))
                .foregroundStyle(seconds <= 60 ? AnyShapeStyle(.red) : AnyShapeStyle(.secondary))
        }
        .font(.footnote.monospacedDigit())
    }
}
