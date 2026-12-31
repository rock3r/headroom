import XCTest

/// Connecting to a hub and what the app shows of it, with a hub that is not there.
@MainActor
final class HubFlowTests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
    }

    func testThePageOfTheHubOpensFromSettings() {
        // There is no such moment, so this device has no hub, whatever was tried here before.
        launch(moment: "none", at: "headroom://overview")
        tap(app.buttons["Settings"])
        tap(app.staticTexts["Headroom Hub"])

        XCTAssertTrue(app.staticTexts["Connect to your hub"].appears())
        let field = app.textFields["Pairing link"]
        tap(field)
        field.typeText("nonsense\n")
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'This is not a pairing link'"))
            .firstMatch.appears())
    }

    func testTheOverviewShowsTheAccountsOfTheHub() {
        launch(moment: "connected-fine", at: "headroom://overview")

        XCTAssertTrue(app.staticTexts["ChatGPT Codex"].firstMatch.appears())
        XCTAssertFalse(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Demo data'")).firstMatch.exists)
    }

    func testAConnectedHubCanBeLeft() {
        launch(moment: "connected-fine", at: "headroom://hub")

        XCTAssertTrue(app.staticTexts["Connected"].appears())
        let leave = app.buttons["Leave hub"]
        // It is the last row, and the list only makes the rows near the screen.
        XCTAssertTrue(eventually {
            if !leave.exists || !leave.isHittable { app.swipeUp() }
            return leave.exists && leave.isHittable
        })
        leave.tap()
        XCTAssertTrue(app.staticTexts["Leave the hub?"].appears())
    }

    func testTheAccountsToMoveCanBeChosen() {
        launch(moment: "connected-fine", at: "headroom://hub")

        tap(app.buttons["Move to hub"])
        XCTAssertTrue(app.navigationBars["Move to hub"].appears())
        tap(app.buttons["Cancel"])
        XCTAssertTrue(app.buttons["Move to hub"].appears())
    }

    func testAHubThatDoesNotAnswerSaysSoOnTheOverview() {
        launch(moment: "connected-unreachable", at: "headroom://overview")

        tap(app.buttons["The hub does not answer"])
        XCTAssertTrue(app.navigationBars["Headroom Hub"].appears())
        XCTAssertTrue(app.buttons["Try again"].appears())
    }

    private func launch(moment: String, at url: String) {
        app.launchArguments = ["-hubMoment", moment, "-openURL", url]
        app.launch()
    }
}
