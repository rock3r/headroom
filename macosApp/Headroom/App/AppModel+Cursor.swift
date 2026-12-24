import HeadroomKit

/// Connecting Cursor to a Grok account, as on iOS and Android.
extension AppModel {
    func connectCursor(accountId: String) {
        cursorAccountId = accountId
        headroom.resets.cursor.start(accountId: accountId)
    }

    func cancelCursor() {
        headroom.resets.cursor.cancel()
        cursorAccountId = nil
    }

    /// The panel closed. A sign-in that is under way goes on in the browser; any other step is done.
    func leaveCursor() {
        guard !(cursorStep is ServiceSignInUiStarting || cursorStep is ServiceSignInUiWaiting) else { return }
        cancelCursor()
    }
}
