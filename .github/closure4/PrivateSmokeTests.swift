import XCTest

/// Simulator-only test: no permissions requested, no accounts, no network or actual device restrictions.
final class PrivateSmokeTests: XCTestCase {
    func testFocusStartStopAndFamilyNavigation() {
        let app = XCUIApplication()
        app.launchArguments += ["-AppleLanguages", "(en)", "-AppleLocale", "en_US"]
        app.launch()
        let start=app.buttons["aman.focus.start"], stop=app.buttons["aman.focus.stop"]
        let remaining=app.staticTexts["aman.focus.remaining"]
        XCTAssertTrue(start.waitForExistence(timeout: 15))
        XCTAssertTrue(remaining.exists)
        start.tap()
        let nonzero=NSPredicate(format:"value != %@", "00:00")
        expectation(for:nonzero,evaluatedWith:remaining)
        waitForExpectations(timeout:5)
        stop.tap()
        expectation(for:NSPredicate(format:"value == %@", "00:00"),evaluatedWith:remaining)
        waitForExpectations(timeout:5)
        let family=app.buttons["aman.family.open"]
        XCTAssertTrue(family.exists)
        family.tap()
        XCTAssertTrue(app.textFields["aman.family.email"].waitForExistence(timeout:10))
        XCTAssertTrue(app.secureTextFields["aman.family.password"].exists)
    }
}
