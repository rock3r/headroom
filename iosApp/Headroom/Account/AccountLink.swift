/// Where a tap leads: an account's detail, scrolled to its resets when `showsResets`.
struct AccountLink: Hashable {
    let accountId: String
    var showsResets = false
    /// Several upcoming windows can open the same account. Zoom back to the one tapped.
    var sourceWindowId: String?
    var layout: AccountLayout?

    /// A resize or a quota update can change the layout without changing the source row.
    var source: AccountLink {
        AccountLink(accountId: accountId, showsResets: showsResets, sourceWindowId: sourceWindowId)
    }

    /// Whether `other` already shows this screen, wherever it was opened from.
    func isShown(by other: AccountLink?) -> Bool {
        other?.accountId == accountId && other?.showsResets == showsResets
    }
}
