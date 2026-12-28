import Foundation
@testable import HeadroomApp
import HeadroomKit
import Testing

@MainActor
struct BrowserPagesTests {
    @Test func aWrongCodeDoesNotOpenThePageAgain() async {
        let model = Fixtures.model([])
        var opened: [String] = []
        let pages = BrowserPages(model: model) { opened.append($0.absoluteString) }
        pages.start()
        func show(_ step: any SignInUi) async {
            model.signInStep = step
            for _ in 0 ..< 20 { await Task.yield() }
        }
        let page = "https://example.com/authorize?state=1"
        await show(SignInUiBrowser(providerId: "claude", providerName: "Claude", authorizationUrl: page, codeRejected: false))
        await show(SignInUiFinishing(providerId: "claude", providerName: "Claude"))
        await show(SignInUiBrowser(providerId: "claude", providerName: "Claude", authorizationUrl: page, codeRejected: true))
        #expect(opened == [page])

        await show(SignInUiStarting(providerId: "claude", providerName: "Claude"))
        await show(SignInUiBrowser(providerId: "claude", providerName: "Claude", authorizationUrl: page, codeRejected: false))
        #expect(opened == [page, page])
    }
}
