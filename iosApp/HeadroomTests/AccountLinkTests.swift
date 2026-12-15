import SwiftUI
import Testing
@testable import HeadroomApp

struct AccountLinkTests {
    @Test func `a notification link matches the account a row opened`() {
        let tapped = AccountLink(accountId: "claude", sourceWindowId: "weekly",
            layout: AccountLayout(size: CGSize(width: 300, height: 120), frames: [:]))
        #expect(AccountLink(accountId: "claude").isShown(by: tapped))
    }

    @Test func `another account or the resets view needs its own screen`() {
        let open = AccountLink(accountId: "claude")
        #expect(!AccountLink(accountId: "codex").isShown(by: open))
        #expect(!AccountLink(accountId: "claude", showsResets: true).isShown(by: open))
        #expect(!AccountLink(accountId: "claude").isShown(by: nil))
    }
}
