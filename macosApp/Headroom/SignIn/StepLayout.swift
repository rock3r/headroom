import HeadroomKit
import SwiftUI

/// The shape every step shares: the provider, what to do, and the controls to do it with.
struct StepLayout<Content: View>: View {
    let provider: ProviderUi?
    let title: LocalizedStringKey
    let detail: LocalizedStringKey?
    @ViewBuilder let content: Content

    var body: some View {
        VStack(spacing: 18) {
            ProviderBadge(provider: provider, size: 56)
            VStack(spacing: 5) {
                Text(title)
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                if let detail {
                    Text(detail)
                        .foregroundStyle(.secondary)
                }
            }
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            content
        }
        .frame(maxWidth: 360)
        .padding(24)
    }
}

/// A quiet line that says Headroom is waiting for something outside it.
struct WaitingLine: View {
    let text: LocalizedStringKey

    var body: some View {
        HStack(spacing: 8) {
            ProgressView().controlSize(.small)
            Text(text).foregroundStyle(.secondary)
        }
        .accessibilityElement(children: .combine)
    }
}

/// Copies a text, and shows for a moment that it did.
struct CopyButton: View {
    let title: LocalizedStringKey
    let text: String
    @State private var copies = 0
    @State private var isCopied = false

    var body: some View {
        Button(action: copy) {
            Label {
                // Both texts take their room, so the button keeps its width.
                ZStack {
                    Text(title).opacity(isCopied ? 0 : 1).accessibilityHidden(isCopied)
                    Text("Copied").opacity(isCopied ? 1 : 0).accessibilityHidden(!isCopied)
                }
            } icon: {
                Image(systemName: isCopied ? "checkmark" : "doc.on.doc")
                    .contentTransition(.symbolEffect(.replace))
            }
        }
        .animation(Motion.swap, value: isCopied)
        .task(id: copies) {
            guard copies > 0 else { return }
            try? await Task.sleep(for: .seconds(1.6))
            if !Task.isCancelled { isCopied = false }
        }
    }

    private func copy() {
        NSPasteboard.general.clearContents()
        NSPasteboard.general.setString(text, forType: .string)
        isCopied = true
        copies += 1
        AccessibilityNotification.Announcement(String(localized: "Copied")).post()
    }
}
