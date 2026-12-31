import HeadroomKit
import SwiftUI

/// Settings, as on Android: accounts, display, appearance, resets and background updates.
struct SettingsView: View {
    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var showsHub: Bool

    /// Opens at the page of the hub, for a pairing link or a banner about the hub.
    init(opensHub: Bool = false) {
        _showsHub = State(initialValue: opensHub)
    }

    var body: some View {
        NavigationStack {
            Group {
                if let settings = model.settings {
                    SettingsForm(settings: settings)
                } else {
                    ProgressView()
                }
            }
            .navigationDestination(isPresented: $showsHub) { HubView() }
            .navigationTitle("Settings")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .confirmationAction) {
                    Button(action: close) {
                        Text("Done").alloFont(.body, weight: 600)
                            .dynamicTypeSize(...DynamicTypeSize.xxxLarge)
                    }
                }
            }
        }
        // The "Try" previews play here: the overview's own layers sit behind this sheet.
        .overlayPreferenceValue(DelightAnchors.self) { anchors in
            ConfettiLayer(anchors: anchors, previews: true)
        }
        .overlay {
            RefreshShimmer(startedAt: model.delights.previewShimmerStartedAt)
                .ignoresSafeArea()
        }
    }

    private func close() {
        dismiss()
    }
}
