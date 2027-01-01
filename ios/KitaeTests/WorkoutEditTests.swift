// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import Testing
@testable import Kitae

/// Fixing a finished workout from its page, and the question about its day's plan when editing
/// ends, as the shared module's `WorkoutEditsTest` checks the database does.
@MainActor
struct WorkoutEditTests {
    /// Saturday 10 October 2026.
    static let today = 20_736
    static let minute: Int64 = 60_000

    let database: KitaeDatabase
    let model: AppModel
    let plan: Plan

    init() throws {
        database = try KitaeDatabase.followingStarterPlan(today: Self.today)
        model = AppModel.testing(database)
        model.clock = { EpochDay.date(Self.today).addingTimeInterval(18 * 3600) }
        model.reload()
        plan = try #require(try database.read { db in try Plans.currentID(db).flatMap { try Plans.plan(db, id: $0) } })
    }

    var pushA: TrainingDay { plan.days[0] }
    var pullA: TrainingDay { plan.days[1] }

    /// A workout of `day` on `date` with every set done, finished after 45 minutes.
    private func workout(_ day: TrainingDay, on date: Int) throws -> Int64 {
        let start = Int64(date) * 86_400_000 + 12 * 60 * Self.minute
        return try database.write { db in
            let id = try Sessions.start(db, dayID: day.id, today: date, now: start)
            for set in try Sessions.exercises(db, sessionID: id, dayID: day.id).flatMap(\.sets) {
                try Sessions.setDone(db, setID: set.id, isDone: true)
            }
            try Sessions.finish(db, sessionID: id, mode: .keepSkipped, addNewSets: false, now: start + 45 * Self.minute)
            return id
        }
    }

    private func plannedSets(_ day: TrainingDay) throws -> [DayExercise] {
        try database.read { db in try Plans.dayExercises(db, dayID: day.id) }
    }

    @Test func theLatestWorkoutOffersToUpdateItsDay() throws {
        let id = try workout(pushA, on: Self.today - 1)
        let editor = try #require(model.pastWorkoutEditor(for: id))
        let first = try #require(editor.exercises.first?.sets.first)
        editor.update(first.id) { $0.weightKg = 32.5 }
        editor.update(first.id) { $0.reps = 8 }
        editor.update(first.id) { $0.type = .failure }
        editor.addSet(to: try #require(editor.exercises.first).id)
        // A set added to a past workout was done; ticking and unticking save straight away.
        let added = try #require(editor.exercises.first?.sets.last)
        #expect(added.isDone)
        #expect(editor.addedSetIDs == [added.id])
        editor.toggleDone(added.id)
        #expect(editor.set(added.id)?.isDone == false)
        editor.toggleDone(added.id)
        let saved = try #require(try database.read { db in try Sessions.exercises(db, sessionID: id, dayID: nil) }.first)
        #expect(saved.sets.count == 4)
        #expect(saved.sets.contains { $0.id == first.id && $0.weightKg == 32.5 && $0.reps == 8 && $0.type == .failure })
        // The plan waits for the answer.
        #expect(try plannedSets(pushA)[0].sets.map(\.weightKg) == [20, 20, 20])

        #expect(editor.finish() == .offersPlan(dayName: "Push A"))
        editor.updatePlan()
        let day = try plannedSets(pushA)[0].sets
        #expect(day.count == 4)
        #expect(day.contains { $0.reps == 8 && $0.weightKg == 32.5 && $0.type == .failure })

        // Records and History read the database once editing ends.
        let revision = model.historyRevision
        model.pastWorkoutEdited()
        #expect(model.historyRevision > revision)
        let bench = try #require(editor.exercises.first).id
        let history = try database.read { db in try Exercises.history(db, exerciseID: bench) }
        #expect(history.first?.sets.contains { $0.weightKg == 32.5 } == true)
    }

    @Test func onlyThisWorkoutLeavesTheDayAlone() throws {
        let id = try workout(pushA, on: Self.today - 1)
        let editor = try #require(model.pastWorkoutEditor(for: id))
        let first = try #require(editor.exercises.first?.sets.first)
        editor.update(first.id) { $0.weightKg = 32.5 }
        #expect(editor.finish() == .offersPlan(dayName: "Push A"))
        // Not answering Update is the same as Only this workout.
        #expect(try plannedSets(pushA)[0].sets.map(\.weightKg) == [20, 20, 20])
    }

    @Test func anOlderWorkoutNeverOffersToRewriteThePlan() throws {
        let older = try workout(pushA, on: Self.today - 3)
        _ = try workout(pushA, on: Self.today - 1)
        let before = try plannedSets(pushA)
        let editor = try #require(model.pastWorkoutEditor(for: older))
        let first = try #require(editor.exercises.first?.sets.first)
        editor.update(first.id) { $0.weightKg = 60 }
        editor.addSet(to: try #require(editor.exercises.first).id)
        #expect(editor.finish() == .done)
        // Even asked, the shared module leaves the plan alone.
        editor.updatePlan()
        #expect(try plannedSets(pushA) == before)
        // The older workout keeps its own corrections.
        let saved = try database.read { db in try Sessions.exercises(db, sessionID: older, dayID: nil) }
        #expect(saved.first?.sets.first?.weightKg == 60)
    }

    @Test func nothingChangedAsksNothing() throws {
        let id = try workout(pullA, on: Self.today - 1)
        let editor = try #require(model.pastWorkoutEditor(for: id))
        #expect(editor.finish() == .done)
        // Setting a value it already has changes nothing.
        let first = try #require(editor.exercises.first?.sets.first)
        editor.update(first.id) { $0.reps = first.reps }
        #expect(!editor.hasChanges)
    }

    @Test func deletingEverySetRemovesTheWorkout() throws {
        let id = try workout(pullA, on: Self.today - 1)
        let editor = try #require(model.pastWorkoutEditor(for: id))
        for set in editor.exercises.flatMap(\.sets) {
            editor.deleteSet(set.id)
        }
        #expect(editor.exercises.isEmpty)
        #expect(editor.finish() == .deleted)
        #expect(try database.read { db in try Sessions.summary(db, id: id) } == nil)
    }

    @Test func theWorkoutInProgressKeepsItsRest() throws {
        let past = try workout(pullA, on: Self.today - 1)
        model.startWorkout(pushA)
        let live = try #require(model.workout)
        live.toggleDone(try #require(live.exercises.first?.sets.first).id)
        #expect(live.rest.isActive)
        let endsAt = live.rest.endsAt

        // It's changed from its own screen, not from History.
        #expect(model.pastWorkoutEditor(for: live.id) == nil)
        let editor = try #require(model.pastWorkoutEditor(for: past))
        let set = try #require(editor.exercises.first?.sets.first)
        editor.toggleDone(set.id)
        editor.toggleDone(set.id)
        // A change made and undone still counts as a change, so this can offer to update the plan.
        #expect(editor.finish() != .deleted)
        model.pastWorkoutEdited()

        #expect(model.workout === live)
        #expect(live.rest.isActive)
        #expect(live.rest.endsAt == endsAt)
        model.discardWorkout()
    }
}
