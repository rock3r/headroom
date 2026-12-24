import XCTest

/// Drives the real app with its sample accounts. These tests take the mouse and the keyboard, so
/// they have a scheme of their own: `macosApp/scripts/ui-test.sh`.
@MainActor
final class PanelUITests: XCTestCase {
    private let app = XCUIApplication()

    // Not async: after a failure in an async setUp, XCTest waits for an async tearDown for ever.
    // XCTest calls both on the main thread.
    override nonisolated func setUp() {
        nonisolated(unsafe) let test = self
        MainActor.assumeIsolated { test.launch() }
    }

    override nonisolated func tearDown() {
        nonisolated(unsafe) let test = self
        MainActor.assumeIsolated { test.app.terminate() }
    }

    private func launch() {
        continueAfterFailure = false
        app.launchEnvironment["HEADROOM_SAMPLE_RUN"] = "1"
        // The panel opens by itself the first time, also when the menu bar has no room for the item.
        app.launchArguments = ["-introduced", "NO",
                               // Near the clock, where a menu bar manager does not hide it.
                               "-NSStatusItem Preferred Position Headroom", "250", "-ApplePersistenceIgnoreState", "YES"]
        app.launch()
        XCTAssertTrue(addButton.waitForExistence(timeout: 10), app.debugDescription)
    }

    private var addButton: XCUIElement { app.buttons["Add Your First Account"].firstMatch }
    private var rail: XCUIElement { app.sliders["Look ahead"].firstMatch }
    /// How far ahead the rail looks.
    private var ahead: String { rail.value.map { "\($0)" } ?? "no value" }

    private func row(_ title: String) -> XCUIElement { app.buttons[title].firstMatch }

    private func text(containing part: String) -> XCUIElement {
        app.staticTexts.matching(NSPredicate(format: "value CONTAINS %@ OR label CONTAINS %@", part, part)).firstMatch
    }

    private func picture(_ name: String) {
        let attachment = XCTAttachment(screenshot: XCUIScreen.main.screenshot())
        attachment.name = name
        attachment.lifetime = .keepAlways
        add(attachment)
    }

    func testARowOpensAndEscapeGoesBackOneStepAtATime() {
        picture("panel")
        row("Claude").click()
        XCTAssertTrue(text(containing: "Session").waitForExistence(timeout: 2))
        picture("row-open")
        app.typeKey(.escape, modifierFlags: [])
        XCTAssertTrue(addButton.exists, "The first Escape only closes the row")
        app.typeKey(.escape, modifierFlags: [])
        XCTAssertTrue(addButton.waitForNonExistence(timeout: 2), "The second closes the panel")
    }

    func testDraggingTheRailLooksAheadAndEscapeComesBack() {
        XCTAssertTrue(rail.waitForExistence(timeout: 1), app.debugDescription)
        let now = ahead
        let start = rail.coordinate(withNormalizedOffset: CGVector(dx: 0.05, dy: 0.4))
        let end = rail.coordinate(withNormalizedOffset: CGVector(dx: 0.8, dy: 0.4))
        start.click(forDuration: 0.1, thenDragTo: end, withVelocity: .slow, thenHoldForDuration: 0.5)
        XCTAssertNotEqual(ahead, now, "Letting go keeps the moment")
        picture("after-the-rail")
        app.typeKey(.escape, modifierFlags: [])
        XCTAssertTrue(addButton.exists, "Escape first goes back to now")
        XCTAssertEqual(ahead, now)
    }

    func testTheKeyboardWalksTheRowsAndTheRail() {
        app.typeKey(.downArrow, modifierFlags: [])
        app.typeKey(.return, modifierFlags: [])
        XCTAssertTrue(text(containing: "Session").waitForExistence(timeout: 2))
        let now = ahead
        app.typeKey(.rightArrow, modifierFlags: [])
        XCTAssertNotEqual(ahead, now)
        for _ in 0 ..< 3 { app.typeKey(.rightArrow, modifierFlags: []) }
        picture("ahead")
    }

    func testARightClickOffersAMenuAndThePanelStays() {
        row("Claude").rightClick()
        let copy = app.menuItems["Copy"].firstMatch
        XCTAssertTrue(copy.waitForExistence(timeout: 2), app.debugDescription)
        picture("row-menu")
        app.typeKey(.escape, modifierFlags: [])
        XCTAssertTrue(addButton.exists, "Escape only closes the menu")
    }

    func testAClickBesideThePanelClosesIt() {
        rail.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: -400, dy: 0)).hover()
        XCTAssertTrue(addButton.exists, "Only a click closes it")
        rail.coordinate(withNormalizedOffset: .zero).withOffset(CGVector(dx: -36, dy: 0)).click()
        XCTAssertTrue(addButton.waitForNonExistence(timeout: 2))
    }

    func testTheMenuBarItemClosesAndOpensThePanel() throws {
        let item = app.statusItems.firstMatch
        try XCTSkipUnless(item.exists && item.isHittable, "The menu bar has no room for the item")
        item.click()
        XCTAssertTrue(addButton.waitForNonExistence(timeout: 2), "A click on the item closes it")
        item.click()
        XCTAssertTrue(addButton.waitForExistence(timeout: 2), "Another one opens it again")
    }

    func testAnotherAppClosesThePanel() {
        // A panel that opened by itself stays for a moment, whatever has the focus.
        Thread.sleep(forTimeInterval: 2)
        XCTAssertTrue(addButton.exists)
        XCUIApplication(bundleIdentifier: "com.apple.finder").activate()
        XCTAssertTrue(addButton.waitForNonExistence(timeout: 2))
    }

    func testSettingsOpenAndEveryTabShows() {
        app.typeKey(",", modifierFlags: .command)
        let window = app.windows["General"]
        XCTAssertTrue(window.waitForExistence(timeout: 5), app.debugDescription)
        XCTAssertFalse(addButton.exists, "The panel makes way")
        for tab in ["Menu Bar", "Accounts", "Notifications", "General"] {
            app.toolbars.buttons[tab].firstMatch.click()
            XCTAssertTrue(app.windows[tab].waitForExistence(timeout: 2))
            Thread.sleep(forTimeInterval: 0.4)
            picture("settings-\(tab)")
        }
        app.typeKey("w", modifierFlags: .command)
        XCTAssertTrue(window.waitForNonExistence(timeout: 2))
    }

    func testAddingAnAccountOffersTheProviders() {
        addButton.click()
        let provider = app.buttons.matching(NSPredicate(format: "label CONTAINS %@", "Z.AI")).firstMatch
        XCTAssertTrue(provider.waitForExistence(timeout: 5), app.debugDescription)
        picture("providers")
        provider.click()
        // An API key is typed here, so no provider's page opens in this test.
        Thread.sleep(forTimeInterval: 0.6)
        picture("api-key")
        app.typeKey("w", modifierFlags: .command)
        XCTAssertTrue(provider.waitForNonExistence(timeout: 2))
    }
}
