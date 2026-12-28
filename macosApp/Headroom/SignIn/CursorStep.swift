import HeadroomKit
import SwiftUI

/// Connects Cursor to a Grok account, whose limits then hold Cursor's too. The page opens in the
/// browser, and Headroom goes on by itself when the user is done there.
struct CursorStep: View {
    /// The Grok accounts to choose from, while none is chosen.
    let accounts: [AccountUi]
    let onDone: () -> Void
    @Environment(AppModel.self) private var model
    @Environment(\.openURL) private var openURL

    var body: some View {
        if let id = model.cursorAccountId {
            connecting(id)
        } else {
            StepLayout(provider: .cursor, title: "Which Grok account?", detail: "Cursor's limits show with the ones of this account.") {
                VStack(spacing: 8) {
                    ForEach(accounts) { account in
                        Button { model.connectCursor(accountId: account.id) } label: {
                            Text(account.title == account.label ? account.title : "\(account.title) · \(account.label)")
                                .lineLimit(1)
                                .truncationMode(.middle)
                                .frame(maxWidth: .infinity)
                        }
                        .controlSize(.large)
                    }
                }
            }
        }
    }

    @ViewBuilder
    private func connecting(_ id: String) -> some View {
        let grok = model.account(id: id)?.title ?? "Grok"
        switch model.cursorStep {
        case let waiting as ServiceSignInUiWaiting:
            StepLayout(
                provider: .cursor, title: "Finish in your browser",
                detail: "Sign in to Cursor on the page that opened. Headroom picks up the result by itself."
            ) {
                WaitingLine(text: "Waiting for the browser")
                HStack {
                    Button("Open the Page Again", systemImage: "safari") {
                        if let url = URL(string: waiting.url) { openURL(url) }
                    }
                    CopyButton(title: "Copy Link", text: waiting.url)
                }
            }
        case is ServiceSignInUiReading:
            WaitingStep(provider: .cursor, title: "Finishing sign-in", detail: String(localized: "Getting your Cursor limits…"))
        case is ServiceSignInUiDone:
            SuccessStep(detail: "Cursor is connected. Its limits show with the ones of \(grok).", onAnother: model.cancelCursor, onDone: onDone)
        case let failed as ServiceSignInUiFailed:
            FailedStep(provider: .cursor, reason: failure(failed)) { model.connectCursor(accountId: id) }
        default:
            WaitingStep(provider: .cursor, title: "Getting the sign-in ready", detail: "Cursor")
        }
    }

    private func failure(_ failed: ServiceSignInUiFailed) -> LocalizedStringKey {
        if let hub = HubTexts.signInError(failed.error) { return hub }
        return switch failed.error {
        case "network": "Headroom could not reach Cursor. Check your connection and try again."
        case "expired": "The sign-in to Cursor took too long. Try again."
        case "differentAccount":
            if let other = failed.otherAccount {
                "That Cursor account is already connected to \(other). Sign in to the Cursor account for this one."
            } else if let expected = failed.expectedAccount {
                "You signed in to a different account. Sign in as \(expected) to update this one."
            } else {
                "You signed in to a different Cursor account. Try again with the one for this account."
            }
        default: "The sign-in to Cursor did not work. Try again."
        }
    }
}

extension ProviderUi {
    /// Cursor has no accounts of its own in HeadroomKit, only a sign-in beside a Grok account's, so
    /// it is no provider there. The logo is the one of Simple Icons.
    static let cursorId = "cursor"

    @MainActor static let cursor = ProviderUi(
        id: cursorId, name: "Cursor", signIn: "browser",
        logoPath: "M11.503.131 1.891 5.678a.84.84 0 0 0-.42.726v11.188c0 .3.162.575.42.724l9.609 5.55a1 1 0 0 0 .998 0l9.61-5.55a.84.84 0 0 0 .42-.724V6.404a.84.84 0 0 0-.42-.726L12.497.131a1.01 1.01 0 0 0-.996 0M2.657 6.338h18.55c.263 0 .43.287.297.515L12.23 22.918c-.062.107-.229.064-.229-.06V12.335a.59.59 0 0 0-.295-.51l-9.11-5.257c-.109-.063-.064-.23.061-.23",
        logoViewport: 24, logoInset: 0
    )
}
