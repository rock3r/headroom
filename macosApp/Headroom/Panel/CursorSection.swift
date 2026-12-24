import HeadroomKit
import SwiftUI

/// Cursor has its own limits for a Grok account, behind a sign-in of its own. This connects it. The
/// page opens in the browser, and the account shows the new limits when the user is back.
struct CursorSection: View {
    let account: AccountUi
    @Environment(AppModel.self) private var model
    @Environment(\.calm) private var calm

    var body: some View {
        VStack(alignment: .leading, spacing: 6) {
            Text("Cursor").fontWeight(.medium)
            content.transition(.opacity)
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .animation(calm ? Motion.swap : Motion.expand, value: stage)
    }

    /// The sign-in, when it is this account's.
    private var step: any ServiceSignInUi {
        guard model.cursorAccountId == account.id else { return ServiceSignInUiIdle.shared }
        // It is connected, but the first read of its limits failed: that has a way on of its own.
        let isOver = model.cursorStep is ServiceSignInUiDone && account.cursorPrompt == "readFailed" && !account.isRefreshing
        return isOver ? ServiceSignInUiIdle.shared : model.cursorStep
    }

    private var stage: String { "\(type(of: step)) \(account.cursorPrompt ?? "")" }

    @ViewBuilder private var content: some View {
        switch step {
        case is ServiceSignInUiStarting, is ServiceSignInUiDone:
            HStack(spacing: 8) {
                ProgressView().controlSize(.small)
                Text("Connecting Cursor…")
            }
            .accessibilityElement(children: .combine)
        case is ServiceSignInUiWaiting:
            detail("Sign in to Cursor in your browser. Headroom carries on when you are done.")
            HStack(spacing: 8) {
                Button("Open the Page Again", action: connect)
                Button("Cancel", action: model.cancelCursor)
            }
            .buttonStyle(ChipButtonStyle())
        case let failed as ServiceSignInUiFailed:
            detail(failure(failed))
            HStack(spacing: 8) {
                Button("Try Again", action: connect)
                Button("Cancel", action: model.cancelCursor)
            }
            .buttonStyle(ChipButtonStyle())
        default:
            if account.cursorPrompt == "readFailed" {
                detail("Cursor is connected, but its limits could not be read this time.")
                Button("Try Again") { model.refresh(accountId: account.id) }
                    .buttonStyle(ChipButtonStyle())
                    .disabled(account.isRefreshing)
            } else {
                detail("Cursor has limits of its own for its models and for Grok Bot. Connect it to see them here.")
                Button("Connect Cursor…", action: connect)
                    .buttonStyle(ChipButtonStyle())
            }
        }
    }

    private func connect() { model.connectCursor(accountId: account.id) }

    private func detail(_ text: LocalizedStringKey) -> some View {
        Text(text)
            .font(.system(size: 11))
            .foregroundStyle(.secondary)
            .fixedSize(horizontal: false, vertical: true)
    }

    private func failure(_ failed: ServiceSignInUiFailed) -> LocalizedStringKey {
        switch failed.error {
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
