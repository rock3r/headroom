import XCTest

/// How long a test waits for the app or iOS. GitHub's simulators can be very slow: iOS once took a
/// minute to show the sign-in prompt. A wait ends as soon as it gets what it waits for, so only a
/// failing test takes this long.
let patience: TimeInterval = 90

extension XCUIElement {
    /// Whether the element is on screen, now or soon.
    @MainActor
    func appears() -> Bool {
        waitForExistence(timeout: patience)
    }
}

extension XCTestCase {
    /// Whether the condition holds, now or soon.
    @MainActor
    func eventually(_ condition: () throws -> Bool) rethrows -> Bool {
        let deadline = Date().addingTimeInterval(patience)
        while true {
            if try condition() { return true }
            if Date() >= deadline { return false }
            RunLoop.current.run(until: Date().addingTimeInterval(0.5))
        }
    }

    /// Taps the element once it is there.
    @MainActor
    func tap(_ element: XCUIElement, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertTrue(element.appears(), "\(element) is missing", file: file, line: line)
        element.tap()
    }
}
