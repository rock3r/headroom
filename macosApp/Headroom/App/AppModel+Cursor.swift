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

    /// The Grok accounts that Cursor can still be connected to.
    var accountsWithoutCursor: [AccountUi] {
        isDemo ? [] : accounts.filter { $0.cursorPrompt == "notLinked" && !$0.signInExpired }
    }
}
