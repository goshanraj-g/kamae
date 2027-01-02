// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import XCTest

/// An exercise's page with real taps: its Best by reps, How to and Recent workouts rows open and
/// close, say so to VoiceOver, and stay as they were left while the page is open. Deadlift, never
/// done in the debug screens' workouts, opens on How to.
final class ExercisePageTests: XCTestCase {
    @MainActor private var app: XCUIApplication { XCUIApplication() }

    override func setUpWithError() throws {
        continueAfterFailure = true
    }

    @MainActor
    func testTheRowsOpenWhenTapped() {
        open("exercise")
        let howTo = row("How to")
        XCTAssertTrue(howTo.waitForExistence(timeout: 30), "Incline Bench's page didn't open")
        XCTAssertEqual(row("Best by reps").value as? String, "Closed")
        XCTAssertEqual(howTo.value as? String, "Closed")
        XCTAssertEqual(row("Recent workouts").value as? String, "Closed")
        XCTAssertFalse(step(1).exists, "How to's steps show while it's closed")

        howTo.tap()
        XCTAssertEqual(howTo.value as? String, "Open")
        XCTAssertTrue(step(1).waitForExistence(timeout: 5), "How to didn't open")

        // Another row opens beside it, and closing one leaves the other open.
        row("Best by reps").tap()
        XCTAssertEqual(row("Best by reps").value as? String, "Open")
        howTo.tap()
        XCTAssertEqual(howTo.value as? String, "Closed")
        XCTAssertEqual(row("Best by reps").value as? String, "Open")
    }

    @MainActor
    func testRecentWorkoutsShowThreeThenMore() {
        open("exercise")
        let recent = row("Recent workouts")
        XCTAssertTrue(recent.waitForExistence(timeout: 30), "Incline Bench's page didn't open")
        recent.tap()
        let more = app.buttons["Show more"]
        XCTAssertTrue(more.waitForExistence(timeout: 5), "five weeks of workouts should have more than three")
        more.tap()
        XCTAssertFalse(more.waitForExistence(timeout: 1))
        XCTAssertEqual(recent.value as? String, "Open")
    }

    @MainActor
    func testTheMenuHasEditAndTheNote() {
        open("exercise")
        let menu = app.buttons["More"]
        XCTAssertTrue(menu.waitForExistence(timeout: 30), "Incline Bench's page didn't open")
        // Incline Bench has a note in the debug screens, which shows under its name.
        XCTAssertTrue(app.buttons.matching(NSPredicate(format: "label BEGINSWITH 'Note: '")).firstMatch.exists)
        menu.tap()
        XCTAssertTrue(app.buttons["Edit"].waitForExistence(timeout: 5))
        XCTAssertTrue(app.buttons["Change the note"].exists)
    }

    @MainActor
    func testAnExerciseNeverDoneOpensOnHowTo() {
        open("howto")
        let howTo = row("How to")
        XCTAssertTrue(howTo.waitForExistence(timeout: 30), "Deadlift's page didn't open")
        XCTAssertEqual(howTo.value as? String, "Open")
        XCTAssertTrue(step(1).exists, "Deadlift's steps don't show")
        XCTAssertTrue(app.staticTexts["Its progress shows here after your first workout with it."].exists)
        XCTAssertFalse(row("Recent workouts").exists, "a page without workouts has a Recent workouts row")
        XCTAssertFalse(row("Best by reps").exists)
    }

    // MARK: Helpers

    @MainActor
    private func open(_ screen: String) {
        let app = app
        app.launchArguments = ["-KitaeScreen", screen]
        app.launch()
    }

    @MainActor
    private func row(_ title: String) -> XCUIElement {
        app.buttons[title]
    }

    /// A How to step, which VoiceOver reads as "Step 1: …".
    @MainActor
    private func step(_ number: Int) -> XCUIElement {
        app.descendants(matching: .any).matching(NSPredicate(format: "label BEGINSWITH %@", "Step \(number): ")).firstMatch
    }
}
