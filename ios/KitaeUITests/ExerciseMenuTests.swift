// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import XCTest

/// The ⋯ beside each exercise of a day's workout, with real taps: Replace swaps one exercise for
/// another in three taps, and Skip leaves its sets for Finish. Both open the example workout of the
/// debug screens, where the first two exercises are done, so they use the third.
final class ExerciseMenuTests: XCTestCase {
    @MainActor private var app: XCUIApplication { XCUIApplication() }

    override func setUpWithError() throws {
        continueAfterFailure = true
    }

    @MainActor
    func testReplacingAnExerciseKeepsItsSets() {
        let (more, name) = open()
        let before = counts()
        more.tap()
        app.buttons["Replace"].tap()
        XCTAssertTrue(app.navigationBars["Replace \(name)"].waitForExistence(timeout: 5), "the picker didn't open")
        // The first exercise offered that the workout doesn't have yet.
        let pick = app.collectionViews.firstMatch.buttons.matching(NSPredicate(format: "enabled == true")).firstMatch
        XCTAssertTrue(pick.waitForExistence(timeout: 5))
        let picked = pick.label
        pick.tap()

        XCTAssertTrue(app.buttons["More for \(picked)"].waitForExistence(timeout: 5), "\(picked) isn't in the workout")
        XCTAssertFalse(app.buttons["More for \(name)"].exists, "\(name) is still in the workout")
        let after = counts()
        XCTAssertEqual(after.all, before.all)
        XCTAssertEqual(after.done, before.done)
    }

    @MainActor
    func testSkippingAnExerciseKeepsItsSetsForFinish() {
        let (more, name) = open()
        let before = counts()
        more.tap()
        app.buttons["Skip"].tap()
        let skipped = app.buttons.matching(NSPredicate(format: "label CONTAINS 'Skipped'")).firstMatch
        XCTAssertTrue(skipped.waitForExistence(timeout: 5), "\(name) doesn't say it's skipped")
        XCTAssertEqual(counts().all, before.all)

        // Tapping the line brings it back.
        skipped.tap()
        XCTAssertFalse(skipped.waitForExistence(timeout: 1))
    }

    // MARK: Helpers

    /// Opens the example workout and returns the third exercise's ⋯ and its name.
    @MainActor
    private func open() -> (XCUIElement, String) {
        let app = app
        app.launchArguments = ["-KitaeScreen", "workout"]
        app.launch()
        let menus = app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'More for '"))
        let more = menus.element(boundBy: 2)
        XCTAssertTrue(more.waitForExistence(timeout: 30), "the workout didn't open")
        return (more, String(more.label.dropFirst("More for ".count)))
    }

    /// The done sets and all sets, from under the workout's title.
    @MainActor
    private func counts() -> (done: Int, all: Int) {
        let title = app.descendants(matching: .any)
            .matching(NSPredicate(format: "label MATCHES '.*[0-9]+/[0-9]+ sets.*'")).firstMatch
        guard title.exists, let found = title.label.firstMatch(of: #/(\d+)/(\d+) sets/#),
              let done = Int(found.1), let all = Int(found.2) else { return (-1, -1) }
        return (done, all)
    }
}
