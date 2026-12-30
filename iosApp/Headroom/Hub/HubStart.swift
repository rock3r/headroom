import AVFoundation
import HeadroomKit
import SwiftUI
import VisionKit

/// Takes the pairing link of a hub: from its code, or pasted.
struct HubStart: View {
    var notice: HubNotice?
    /// Of the hub that the notice is about.
    var address: String?
    let hub: HeadroomHub
    /// Nil when there is nothing to go back to.
    var onCancel: (() -> Void)?
    @State private var link = ""
    /// The last text that the user tried and that is no link.
    @State private var wrongLink: String?
    @State private var isScanning = false
    @State private var scanProblem: ScanProblem?
    @Environment(\.openURL) private var openURL

    private enum ScanProblem { case notAllowed, failed }

    var body: some View {
        if notice == .removeindashboard {
            HubTroubleSection(trouble: HubTrouble(
                tone: .caution, title: "The hub still lists this device",
                detail: "This device has left, but the hub did not answer. Remove this device in the hub's dashboard too.",
                main: .openDashboard
            ), address: address)
        }
        Section {
            HubStepTitle(
                title: "Connect to your hub",
                detail: canScan
                    ? "In your hub's dashboard, select Add device. Then scan the code that it shows."
                    : "In your hub's dashboard, select Add device. Then copy the link that it shows."
            )
            if canScan {
                Button("Scan the code", systemImage: "qrcode.viewfinder") { Task { await scan() } }
                    .fullScreenCover(isPresented: $isScanning) {
                        HubScanner(isLink: hub.isPairingLink, onLink: hub.open) { scanProblem = .failed }
                    }
            }
            switch scanProblem {
            case .notAllowed:
                HubWarning(text: "Headroom may not use the camera. Allow it in the app settings, or paste the link below.")
                Button("Open app settings") {
                    if let url = URL(string: UIApplication.openSettingsURLString) { openURL(url) }
                }
            case .failed:
                HubWarning(text: "The scanner did not open. Copy the link from the dashboard and paste it below.")
            case nil: EmptyView()
            }
        }
        Section {
            HStack {
                TextField("Pairing link", text: $link, prompt: Text(verbatim: "headroom://hub?…"))
                    .accessibilityLabel("Pairing link")
                    .textInputAutocapitalization(.never)
                    .autocorrectionDisabled()
                    .keyboardType(.URL)
                    .submitLabel(.go)
                    .onSubmit(connect)
                    .onChange(of: link) {
                        // A whole link leaves nothing to decide. The next step asks before it contacts the hub.
                        if hub.isPairingLink(text: link) { hub.open(link: link) }
                    }
                PasteButton(payloadType: String.self) { texts in
                    guard let text = texts.first else { return }
                    Task { @MainActor in
                        link = text
                        connect()
                    }
                }
                .labelStyle(.iconOnly)
            }
            if isWrong {
                HubWarning(text: "This is not a pairing link. Copy the whole link from the dashboard: it starts with headroom://hub.")
            }
            if let onCancel { Button("Cancel", role: .cancel, action: onCancel) }
        } header: {
            if canScan { Text("Or use the link") }
        } footer: {
            Text("Headroom Hub is a server that you run yourself, on a computer that is always on. It looks after your accounts for all your devices.")
                .alloFont(.footnote)
        }
    }

    /// The app can also be opened with a link that is not whole.
    private var isWrong: Bool { link.isEmpty ? notice == .notalink : wrongLink == link }

    /// Some devices cannot read codes, and neither can the simulator.
    private var canScan: Bool { DataScannerViewController.isSupported }

    private func scan() async {
        scanProblem = nil
        // It only asks the first time.
        guard await AVCaptureDevice.requestAccess(for: .video) else { return scanProblem = .notAllowed }
        if DataScannerViewController.isAvailable { isScanning = true } else { scanProblem = .failed }
    }

    private func connect() {
        if link.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty { return }
        if hub.isPairingLink(text: link) { hub.open(link: link) } else { wrongLink = link }
    }
}
