import HeadroomKit
import SwiftUI

/// A step with nothing for the user to do.
struct WaitingStep: View {
    let provider: ProviderUi?
    let title: LocalizedStringKey
    let detail: String

    var body: some View {
        StepLayout(provider: provider, title: title, detail: "\(detail)") {
            ProgressView().controlSize(.small)
        }
    }
}

struct SuccessStep: View {
    let accountLabel: String
    /// Goes back to the providers, or nil when only this account was to be signed in.
    let onAnother: (() -> Void)?
    let onDone: () -> Void
    @FocusState private var isDoneFocused: Bool

    var body: some View {
        VStack(spacing: 18) {
            SuccessMark()
            VStack(spacing: 5) {
                Text("You're all set")
                    .font(.title2.bold())
                    .accessibilityAddTraits(.isHeader)
                Text("Signed in as \(accountLabel). Your limits are in the menu bar.")
                    .foregroundStyle(.secondary)
            }
            .multilineTextAlignment(.center)
            .fixedSize(horizontal: false, vertical: true)
            HStack {
                if let onAnother { Button("Add Another", action: onAnother) }
                Button("Done", action: onDone)
                    .keyboardShortcut(.defaultAction)
                    .focused($isDoneFocused)
            }
            .controlSize(.large)
        }
        .frame(maxWidth: 360)
        .padding(24)
        .onAppear { isDoneFocused = true }
    }
}

/// A disc that settles in while its check mark is drawn.
private struct SuccessMark: View {
    @State private var isDrawn = false
    @Environment(\.calm) private var calm

    var body: some View {
        ZStack {
            Circle()
                .fill(.green.gradient)
                .scaleEffect(isDrawn || calm ? 1 : 0.9)
                .opacity(isDrawn ? 1 : 0)
                .animation(.timingCurve(0.23, 1, 0.32, 1, duration: 0.25), value: isDrawn)
            CheckShape()
                .trim(from: 0, to: isDrawn || calm ? 1 : 0)
                .stroke(.white, style: StrokeStyle(lineWidth: 5, lineCap: .round, lineJoin: .round))
                .padding(17)
                .animation(.timingCurve(0.77, 0, 0.175, 1, duration: 0.35).delay(0.12), value: isDrawn)
        }
        .frame(width: 60, height: 60)
        .accessibilityHidden(true)
        .onAppear { isDrawn = true }
    }
}

private struct CheckShape: Shape {
    func path(in rect: CGRect) -> Path {
        Path { path in
            path.move(to: CGPoint(x: rect.minX, y: rect.minY + rect.height * 0.55))
            path.addLine(to: CGPoint(x: rect.minX + rect.width * 0.37, y: rect.minY + rect.height * 0.88))
            path.addLine(to: CGPoint(x: rect.maxX, y: rect.minY + rect.height * 0.14))
        }
    }
}

struct FailedStep: View {
    let provider: ProviderUi?
    /// Why the sign-in stopped, as HeadroomKit names it.
    let error: String
    let onRetry: () -> Void

    var body: some View {
        StepLayout(provider: provider, title: "Sign-in did not finish", detail: Texts.signInError(error)) {
            Button("Try Again", action: onRetry)
                .keyboardShortcut(.defaultAction)
                .controlSize(.large)
        }
    }
}
