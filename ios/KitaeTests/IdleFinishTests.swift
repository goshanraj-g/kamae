// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import Testing
@testable import Kitae

/// A workout left open for two hours is finished for people, at the time of its last change.
@MainActor
final class IdleFinishTests {
    let name = "KitaeTests.idle.\(UUID().uuidString)"
    let defaults: UserDefaults
    /// When the workouts start, a few hours before now, so a model opened now sees them idle.
    let start = Date.now.addingTimeInterval(-5 * 3600)
    /// The time the model goes by, from `start`.
    var elapsed: TimeInterval = 0

    init() throws {
        defaults = try #require(UserDefaults(suiteName: name))
    }

    deinit {
        defaults.removePersistentDomain(forName: name)
    }

    private func makeModel(_ database: KitaeDatabase) -> AppModel {
        let model = AppModel(
            database: database,
            restStore: .none,
            activityStore: WorkoutActivityStore(defaults: defaults),
            settingsStore: .none,
            backups: .none,
            liveActivities: false,
            restAlerts: false
        )
        model.settings.backUpAfterWorkouts = false
        model.clock = { [unowned self] in start.addingTimeInterval(elapsed) }
        return model
    }

    /// A model with a workout of the first day going, started at `start`.
    private func started() throws -> (AppModel, Workout) {
        let model = makeModel(try KitaeDatabase.followingStarterPlan())
        let day = try #require(model.selectedDay)
        model.startWorkout(day, at: start)
        return (model, try #require(model.workout))
    }

    private func finishedAt(_ database: KitaeDatabase, _ id: Int64) throws -> Int64? {
        try database.read { db in
            try Int64.fetchOne(db, sql: "SELECT finishedAt FROM sessions WHERE id = ? AND isFinished = 1", arguments: [id])
        }
    }

    @Test func aWorkoutLeftForTwoHoursEndsAtItsLastSet() throws {
        let (model, workout) = try started()
        let id = workout.id
        elapsed = 30 * 60
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        let lastSet = model.clock()

        elapsed += 2 * 3600 - 1
        model.sceneBecameActive()
        #expect(model.workout?.id == id)

        elapsed += 1
        model.sceneBecameActive()
        #expect(model.workout == nil)
        #expect(try finishedAt(model.database, id) == lastSet.epochMilliseconds)
        #expect(model.idleFinish?.text == "Kamae finished Push A for you after 2 hours without a set.")
        // Finish without asking: the sets not done stay as skipped.
        let sets = try model.database.read { db in try Sessions.doneSets(db, sessionID: id) }
        #expect(sets.count == 1)
        #expect(WorkoutActivityStore(defaults: defaults).load() == nil)
    }

    @Test func everyChangeToASetStartsTheTwoHoursAgain() throws {
        let (model, workout) = try started()
        let first = try #require(workout.exercises.first?.sets.first)
        workout.toggleDone(first.id)
        elapsed = 90 * 60
        workout.update(first.id) { $0.reps += 1 }
        elapsed += 90 * 60
        model.sceneBecameActive()
        #expect(model.workout?.id == workout.id)
        #expect(WorkoutActivityStore(defaults: defaults).load()?.at == start.addingTimeInterval(90 * 60).epochMilliseconds)
    }

    @Test func aWorkoutWithNothingDoneIsDiscarded() throws {
        let (model, workout) = try started()
        let id = workout.id
        elapsed = 2 * 3600
        model.sceneBecameActive()
        #expect(model.workout == nil)
        #expect(try model.database.read { db in try Sessions.session(db, id: id) } == nil)
        #expect(model.idleFinish?.wasDiscarded == true)
    }

    @Test func openingKamaeAgainFinishesItOnTheDayItWasDone() throws {
        let (model, workout) = try started()
        let id = workout.id
        elapsed = 20 * 60
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        let lastSet = model.clock()

        // Hours later, Kamae opens again and goes by the real time.
        let reopened = AppModel(
            database: model.database,
            restStore: .none,
            activityStore: WorkoutActivityStore(defaults: defaults),
            settingsStore: .none,
            backups: .none,
            liveActivities: false,
            restAlerts: false
        )
        #expect(reopened.workout == nil)
        #expect(try finishedAt(model.database, id) == lastSet.epochMilliseconds)
        #expect(reopened.idleFinish != nil)
    }

    @Test func aWorkoutFromAnOlderVersionGetsItsTwoHoursFromNow() throws {
        let (model, workout) = try started()
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        // Nothing kept, as before this version.
        WorkoutActivityStore(defaults: defaults).save(nil)
        elapsed = 4 * 3600
        model.sceneBecameActive()
        #expect(model.workout?.id == workout.id)
        #expect(WorkoutActivityStore(defaults: defaults).load()?.at == model.clock().epochMilliseconds)

        elapsed += 2 * 3600
        model.sceneBecameActive()
        #expect(model.workout == nil)
        #expect(try finishedAt(model.database, workout.id) == start.addingTimeInterval(4 * 3600).epochMilliseconds)
    }

    @Test func anotherWorkoutsTimeNeverFinishesThisOne() throws {
        let (model, workout) = try started()
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        WorkoutActivityStore(defaults: defaults).record(workoutID: workout.id + 1, at: start)
        elapsed = 3 * 3600
        model.sceneBecameActive()
        #expect(model.workout?.id == workout.id)
        #expect(WorkoutActivityStore(defaults: defaults).load()?.workoutID == workout.id)
    }

    @Test func finishingOrDiscardingForgetsTheTime() throws {
        let (model, workout) = try started()
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        #expect(WorkoutActivityStore(defaults: defaults).load()?.workoutID == workout.id)
        model.finishWorkout(.keepSkipped, addNewSets: false)
        #expect(WorkoutActivityStore(defaults: defaults).load() == nil)

        let day = try #require(model.selectedDay)
        model.startWorkout(day, at: start)
        #expect(WorkoutActivityStore(defaults: defaults).load() != nil)
        model.discardWorkout()
        #expect(WorkoutActivityStore(defaults: defaults).load() == nil)
    }
}
