import AppKit
import HeadroomKit

/// Opens the providers' sign-in pages in the user's own browser, where they may be signed in
/// already. HeadroomKit waits for the answer on this Mac, so the browser needs nothing from
/// Headroom, and the page opens whether the panel or a window asked for it.
@MainActor
final class BrowserPages {
    private let model: AppModel
    private let open: (URL) -> Void
    private var signInPage: String?
    private var zCodePage: Page?
    private var cursorPage: Page?

    /// The page to show, and how many times it was asked for, so asking again opens it again.
    private struct Page: Equatable {
        let url: String
        let opened: Int32
    }

    init(model: AppModel, open: @escaping (URL) -> Void = { NSWorkspace.shared.open($0) }) {
        self.model = model
        self.open = open
    }

    func start() {
        follow { [weak self] in self?.showSignIn() }
        follow { [weak self] in
            guard let self else { return }
            show(model.zCodeStep, last: &zCodePage)
        }
        follow { [weak self] in
            guard let self else { return }
            show(model.cursorStep, last: &cursorPage)
        }
    }

    private func showSignIn() {
        // While a pasted code is tested. If it is wrong, the user is still on the same page.
        if model.signInStep is SignInUiFinishing { return }
        let page = (model.signInStep as? SignInUiBrowser)?.authorizationUrl
        defer { signInPage = page }
        if let page, page != signInPage, let url = URL(string: page) { open(url) }
    }

    private func show(_ step: any ServiceSignInUi, last: inout Page?) {
        let page = (step as? ServiceSignInUiWaiting).map { Page(url: $0.url, opened: $0.opened) }
        defer { last = page }
        if let page, page != last, let url = URL(string: page.url) { open(url) }
    }
}
