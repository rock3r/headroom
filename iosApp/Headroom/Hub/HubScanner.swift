import SwiftUI
import VisionKit

/// The camera, until it sees the code of a hub.
struct HubScanner: View {
    let isLink: (String) -> Bool
    let onLink: (String) -> Void
    /// The camera stopped by itself.
    let onFailure: () -> Void
    @State private var isWrong = false
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            HubCamera(onText: found) {
                onFailure()
                dismiss()
            }
            .ignoresSafeArea()
            .overlay(alignment: .bottom) {
                Text(isWrong
                    ? "This is not a code from a hub. Scan the one that the dashboard shows after Add device."
                    : "Point the camera at the code in the dashboard.")
                    .alloFont(.subheadline)
                    .multilineTextAlignment(.center)
                    .padding(16)
                    .background(.regularMaterial, in: .rect(cornerRadius: 20))
                    .padding()
            }
            .navigationTitle("Scan the code")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel") { dismiss() }
                }
            }
        }
    }

    private func found(_ text: String) {
        guard isLink(text) else {
            if !isWrong { AccessibilityNotification.Announcement("This is not a code from a hub.").post() }
            isWrong = true
            return
        }
        dismiss()
        onLink(text)
    }
}

private struct HubCamera: UIViewControllerRepresentable {
    let onText: (String) -> Void
    let onFailure: () -> Void

    func makeUIViewController(context: Context) -> DataScannerViewController {
        let scanner = DataScannerViewController(recognizedDataTypes: [.barcode(symbologies: [.qr])], isHighlightingEnabled: true)
        scanner.delegate = context.coordinator
        return scanner
    }

    func updateUIViewController(_ scanner: DataScannerViewController, context: Context) {
        context.coordinator.view = self
        guard !scanner.isScanning, !context.coordinator.isOver else { return }
        do {
            try scanner.startScanning()
        } catch {
            context.coordinator.end()
        }
    }

    static func dismantleUIViewController(_ scanner: DataScannerViewController, coordinator _: Coordinator) {
        scanner.stopScanning()
    }

    func makeCoordinator() -> Coordinator { Coordinator(view: self) }

    @MainActor
    final class Coordinator: DataScannerViewControllerDelegate {
        var view: HubCamera
        private(set) var isOver = false

        init(view: HubCamera) { self.view = view }

        func dataScanner(_: DataScannerViewController, didAdd addedItems: [RecognizedItem], allItems _: [RecognizedItem]) {
            for case let .barcode(code) in addedItems {
                if !isOver, let text = code.payloadStringValue { view.onText(text) }
            }
        }

        func dataScanner(_: DataScannerViewController, becameUnavailableWithError _: DataScannerViewController.ScanningUnavailable) {
            end()
        }

        func end() {
            guard !isOver else { return }
            isOver = true
            // Not during the update of the view that this closes.
            Task { view.onFailure() }
        }
    }
}
