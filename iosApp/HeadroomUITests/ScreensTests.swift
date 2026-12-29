import UIKit
import XCTest

/// The tabs, the detail screen and Settings, over the demo data.
@MainActor
final class ScreensTests: XCTestCase {
    private var app: XCUIApplication!

    override func setUp() async throws {
        continueAfterFailure = false
        app = XCUIApplication()
        app.launch()
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'Demo data'")).firstMatch.appears())
    }

    func testTheResetsTabListsTheUpcomingResets() {
        app.tabBars.buttons["Resets"].tap()

        XCTAssertTrue(app.staticTexts["Upcoming"].appears())
        XCTAssertTrue(scrollTo(app.staticTexts["Used when each window reset"]))
    }

    func testUpcomingResetsShowCadenceBeforeOptionalWindowName() {
        app.tabBars.buttons["Resets"].tap()

        let claudeRows = app.staticTexts.matching(identifier: "Claude · Weekly")
        XCTAssertTrue(claudeRows.firstMatch.appears())
        XCTAssertTrue(app.staticTexts["all models"].appears())
        XCTAssertTrue(app.staticTexts["Opus"].appears())
        XCTAssertTrue(app.staticTexts["ChatGPT Codex · Weekly"].appears())
        XCTAssertEqual(claudeRows.count, 2)
        XCTAssertFalse(app.staticTexts["Weekly · all models"].exists)
    }

    func testReturningFromAnUpcomingResetKeepsBothWindowsAccessible() {
        app.tabBars.buttons["Resets"].tap()
        let opus = app.staticTexts["Opus"]
        XCTAssertTrue(opus.appears())
        opus.tap()
        let detail = app.navigationBars["Claude"]
        XCTAssertTrue(detail.appears())
        detail.buttons["Resets"].tap()
        XCTAssertTrue(opus.appears())
        XCTAssertTrue(eventually { opus.isHittable && app.staticTexts["all models"].isHittable })
    }

    func testDemoResetAlertsShowTheirStateWithoutAllowingChanges() {
        app.tabBars.buttons["Resets"].tap()

        let label = "Demo reset alert for Grok, on"
        XCTAssertTrue(app.staticTexts[label].appears())
        XCTAssertFalse(app.buttons[label].exists)
    }

    func testTheDetailShowsPaceInLimits() {
        app.staticTexts["Claude"].firstMatch.tap()

        XCTAssertTrue(app.staticTexts["Limits"].appears())
        XCTAssertTrue(app.staticTexts.matching(NSPredicate(format: "label ENDSWITH 'over pace'"))
            .firstMatch.appears())
    }

    func testTheStatsTabShowsExampleStats() {
        app.tabBars.buttons["Stats"].tap()

        XCTAssertTrue(app.staticTexts["Example stats from demo data"].appears())
        XCTAssertTrue(scrollTo(app.staticTexts["Usage by provider"]))
    }

    func testTappingTheHeatmapShowsTheSelectedHour() {
        app.terminate()
        app.launchArguments = ["-openURL", "headroom://stats"]
        app.launch()

        let grid = app.descendants(matching: .any)["Usage heatmap"].firstMatch
        XCTAssertTrue(scrollTo(grid))
        if grid.frame.minY < app.frame.height * 0.2 {
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.4))
            start.press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.65)))
        } else if grid.frame.maxY > app.frame.height * 0.85 {
            let start = app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.7))
            start.press(forDuration: 0.1, thenDragTo: app.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.45)))
        }
        grid.coordinate(withNormalizedOffset: CGVector(dx: 0.5, dy: 0.35)).tap()
        XCTAssertTrue(eventually { hour(of: grid) != nil })
        let firstHour = hour(of: grid)
        grid.coordinate(withNormalizedOffset: CGVector(dx: 0.65, dy: 0.55)).tap()
        XCTAssertTrue(eventually { hour(of: grid).map { $0 != firstHour } == true })
    }

    /// What the heatmap says about the selected hour, or nil while none is selected.
    private func hour(of grid: XCUIElement) -> String? {
        (grid.value as? String).flatMap { $0.contains("percentage points used") ? $0 : nil }
    }

    func testTheColoursListSelectsAPalette() {
        app.buttons["Settings"].tap()
        let colours = app.staticTexts["Colours"]
        XCTAssertTrue(scrollTo(colours))
        colours.tap()

        let coral = app.buttons["Coral"]
        XCTAssertTrue(coral.appears())
        coral.tap()
        XCTAssertTrue(eventually { coral.isSelected })
        let system = app.buttons["System"]
        system.tap()
        XCTAssertTrue(eventually { system.isSelected })
    }

    func testTheThemeSelectionPersistsWhenSettingsReopens() {
        app.buttons["Settings"].tap()
        chooseTheme("Dark")
        tap(app.buttons["Light"])
        app.navigationBars["Theme"].buttons["Settings"].tap()
        tap(app.buttons["Done"])

        app.buttons["Settings"].tap()
        let theme = app.staticTexts["Theme"]
        XCTAssertTrue(scrollTo(theme))
        theme.tap()
        let light = app.buttons["Light"]
        XCTAssertTrue(light.appears())
        XCTAssertTrue(eventually { light.isSelected })
        app.buttons["System"].tap()
    }

    private func chooseTheme(_ name: String) {
        let theme = app.staticTexts["Theme"]
        XCTAssertTrue(scrollTo(theme))
        theme.tap()
        let choice = app.buttons[name]
        XCTAssertTrue(choice.appears())
        choice.tap()
    }

    func testSystemThemeRestoresTheOpenSheetAppearance() throws {
        // Headless CI simulators ignore XCUIDevice.appearance writes, so test against
        // whichever system appearance the simulator is already running in.
        app.buttons["Settings"].tap()
        chooseTheme("System")
        let systemIsDark = switch XCUIDevice.shared.appearance {
        case .dark: true
        case .light: false
        default: try screenIsDark()
        }
        XCTAssertTrue(try eventually { try screenIsDark() == systemIsDark })

        let opposite = systemIsDark ? "Light" : "Dark"
        app.buttons[opposite].tap()
        XCTAssertTrue(try eventually { try screenIsDark() != systemIsDark })

        app.buttons["System"].tap()
        XCTAssertTrue(eventually { app.buttons["System"].isSelected })
        XCTAssertTrue(try eventually { try screenIsDark() == systemIsDark })
        app.navigationBars["Theme"].buttons["Settings"].tap()
        tap(app.buttons["Done"])
        XCTAssertTrue(try eventually { try screenIsDark() == systemIsDark })
    }

    private func screenIsDark() throws -> Bool {
        let image = try XCTUnwrap(XCUIScreen.main.screenshot().image.cgImage)
        let body = try XCTUnwrap(image.cropping(to: CGRect(
            x: 0, y: image.height / 4, width: image.width, height: image.height * 3 / 4
        )))
        let context = try XCTUnwrap(CGContext(
            data: nil, width: 1, height: 1, bitsPerComponent: 8, bytesPerRow: 1,
            space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue
        ))
        context.interpolationQuality = .medium
        context.draw(body, in: CGRect(x: 0, y: 0, width: 1, height: 1))
        return try XCTUnwrap(context.data).load(as: UInt8.self) < 128
    }

    func testTheDetailShowsWhereTheWindowIsHeading() {
        app.staticTexts["Claude"].firstMatch.tap()

        let projection = app.staticTexts.containing(NSPredicate(format: "label BEGINSWITH 'At this rate'")).firstMatch
        XCTAssertTrue(app.navigationBars["Claude"].appears())
        // The chart is below the limits.
        XCTAssertTrue(scrollTo(projection))
    }

    func testTheHistoryChartTogglesLimitsInLimitsOrder() {
        app.staticTexts["Claude"].firstMatch.tap()

        let weekly = app.buttons["chart-limit-Weekly"]
        let opus = app.buttons["chart-limit-Opus"]
        XCTAssertTrue(scrollTo(opus))
        XCTAssertLessThan(weekly.frame.minX, opus.frame.minX)
        XCTAssertFalse(app.buttons["chart-limit-Session"].exists)
        XCTAssertTrue(eventually { weekly.isSelected && opus.isSelected })

        opus.tap()
        XCTAssertTrue(eventually { !opus.isSelected })
        // The last limit on the chart stays on.
        weekly.tap()
        XCTAssertTrue(weekly.isSelected)
        opus.tap()
        XCTAssertTrue(eventually { opus.isSelected })
    }

    func testTheHistoryChartLetsTheListScroll() {
        app.staticTexts["Claude"].firstMatch.tap()
        let weekly = app.buttons["chart-limit-Weekly"]
        XCTAssertTrue(scrollTo(weekly))
        app.swipeUp()
        let chart = app.otherElements["usage-history-chart"].firstMatch
        let before = chart.frame.minY
        chart.swipeDown()
        // The list scrolled back up: the chart moved down, or off the screen.
        XCTAssertTrue(eventually { !chart.exists || chart.frame.minY > before + 40 })
    }

    func testSettingsSwitchesTheOverviewToWhatIsLeft() {
        setQuotaDisplay("Left")
        // The big number on each card says what it measures.
        XCTAssertTrue(app.staticTexts["weekly left"].firstMatch.appears())

        setQuotaDisplay("Used")
        XCTAssertTrue(app.staticTexts["weekly used"].firstMatch.appears())
    }

    func testAllResetsOpensTheResetsTab() {
        app.buttons["All resets"].tap()

        XCTAssertTrue(app.staticTexts["Upcoming"].appears())
    }

    func testAnAccountLinkOpensItsDetail() {
        app.terminate()
        app.launchArguments = ["-openURL", "headroom://account/demo-codex"]
        app.launch()

        XCTAssertTrue(app.navigationBars.staticTexts["ChatGPT Codex"].appears())
        XCTAssertTrue(app.staticTexts["Limits"].appears())
    }

    func testGrokOffersCursorConnectionWithoutSigningInDemoAccounts() {
        app.terminate()
        app.launchArguments = ["-openURL", "headroom://account/demo-grok"]
        app.launch()

        XCTAssertTrue(app.navigationBars.staticTexts["Grok"].appears())
        let connect = app.buttons["Connect Cursor"]
        XCTAssertTrue(scrollTo(connect))
        XCTAssertFalse(connect.isEnabled, "Demo accounts must not start a real Cursor sign-in")
    }

    func testSettingsListsTheOpenSourceLicences() {
        app.buttons["Settings"].tap()
        XCTAssertTrue(app.staticTexts["Accounts"].appears())
        XCTAssertFalse(app.staticTexts["Accounts, display and updates"].exists)
        let historyToggle = app.switches.matching(NSPredicate(format: "label BEGINSWITH 'Keep long-term history'")).firstMatch
        XCTAssertTrue(scrollTo(historyToggle))
        // The simulator keeps this setting. A try that ended in the middle leaves it off for the next.
        let before = historyToggle.value as? String
        XCTAssertTrue(["0", "1"].contains(before))
        historyToggle.switches.firstMatch.tap()
        XCTAssertTrue(eventually { historyToggle.value as? String == (before == "1" ? "0" : "1") })
        historyToggle.switches.firstMatch.tap()
        XCTAssertTrue(eventually { historyToggle.value as? String == before })

        let licences = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Open-source licences'")).firstMatch
        // Asking whether a row the list is still laying out is hittable fails the test.
        XCTAssertTrue(scrollTo(licences))
        licences.tap()

        let ktor = app.staticTexts.matching(NSPredicate(format: "label BEGINSWITH 'ktor-client-core'")).firstMatch
        XCTAssertTrue(scrollTo(ktor))
    }

    /// Scrolls until `element` shows: a list only has the rows on screen.
    private func scrollTo(_ element: XCUIElement) -> Bool {
        // The short wait lets a slow screen finish loading before the first swipe.
        var swipes = 0
        while swipes < 6, !element.waitForExistence(timeout: 1) {
            app.swipeUp()
            swipes += 1
        }
        return element.appears()
    }

    private func setQuotaDisplay(_ choice: String) {
        app.buttons["Settings"].tap()
        // A picker's label carries its value: "Show quotas as, Used".
        let picker = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Show quotas as'")).firstMatch
        XCTAssertTrue(picker.appears())
        picker.tap()
        tap(app.buttons[choice])
        tap(app.buttons["Done"])
    }
}
