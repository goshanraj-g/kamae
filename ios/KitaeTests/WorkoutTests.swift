// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import Testing
@testable import Kitae

/// Starting, changing and finishing workouts in the database, checked against what
/// Kitae for Android stores.
struct SessionTests {
    static let today = 20_736
    static let now: Int64 = 1_791_640_000_000

    let database: KitaeDatabase
    let plan: Plan

    init() throws {
        database = try KitaeDatabase.followingStarterPlan(today: Self.today)
        plan = try #require(try database.read { db in try Plans.currentID(db).flatMap { try Plans.plan(db, id: $0) } })
    }

    var pushA: TrainingDay { plan.days[0] }
    var pullA: TrainingDay { plan.days[1] }

    private func start(_ day: TrainingDay, on date: Int = today) throws -> Int64 {
        try database.write { db in try Sessions.start(db, dayID: day.id, today: date, now: Self.now) }
    }

    private func sets(_ sessionID: Int64) throws -> [Row] {
        try database.read { db in
            try Row.fetchAll(db, sql: "SELECT * FROM sets WHERE sessionId = ? ORDER BY `order`, id", arguments: [sessionID])
        }
    }

    private func exercises(_ sessionID: Int64, _ day: TrainingDay) throws -> [WorkoutExercise] {
        try database.read { db in try Sessions.exercises(db, sessionID: sessionID, dayID: day.id) }
    }

    private func plannedSets(_ day: TrainingDay) throws -> [DayExercise] {
        try database.read { db in try Plans.dayExercises(db, dayID: day.id) }
    }

    @Test func startCopiesTheDaysSets() throws {
        let id = try start(pushA)
        let session = try #require(try database.read { db in try Row.fetchOne(db, sql: "SELECT * FROM sessions WHERE id = ?", arguments: [id]) })
        #expect(session["date"] as Int == Self.today)
        #expect(session["planId"] as Int64 == plan.id)
        #expect(session["routineId"] as Int64 == pushA.id)
        #expect(session["isFinished"] as Bool == false)
        #expect(session["startedAt"] as Int64? == Self.now)
        #expect(session["finishedAt"] as Int64? == nil)

        let rows = try sets(id)
        let planned = pushA.exercises.flatMap(\.sets)
        #expect(rows.count == planned.count)
        #expect(rows.map { $0["order"] as Int } == Array(0..<planned.count))
        #expect(rows.map { $0["routineSetId"] as Int64 } == planned.map(\.id))
        #expect(rows.allSatisfy { $0["isCompleted"] as Bool == false && $0["rir"] as Int == 2 })
    }

    @Test func exercisesWithoutWeightGetNone() throws {
        // A day planned before leg raises stopped using weight, with Kitae for Android's 20 kg.
        try database.write { db in
            try db.execute(sql: """
                UPDATE routine_sets SET weight = 20
                WHERE routineExerciseId IN (SELECT id FROM routine_exercises WHERE exerciseId = 20)
                """)
        }
        let id = try start(pushA)
        let legRaises = try #require(try exercises(id, pushA).first { $0.exercise.libraryKey == "lying-leg-raises" })
        #expect(!legRaises.exercise.usesWeight)
        #expect(!legRaises.sets.isEmpty && legRaises.sets.allSatisfy { $0.weightKg == 0 })

        // Nor do sets added during the workout or to the plan.
        try database.write { db in
            _ = try Sessions.addSet(db, sessionID: id, exerciseID: 20, set: SetDraft(reps: 12, weightKg: 20))
        }
        #expect(try sets(id).filter { $0["exerciseId"] as Int64 == 20 }.allSatisfy { $0["weight"] as Double == 0 })
        let slot = try #require(pushA.exercises.first { $0.exercise.id == 20 })
        let planned = try database.write { db in try Plans.addSet(db, slotID: slot.id, set: SetDraft(reps: 10, weightKg: 20)) }
        #expect(try database.read { db in try Double.fetchOne(db, sql: "SELECT weight FROM routine_sets WHERE id = ?", arguments: [planned]) } == 0)
        // Exercises that use weight keep theirs.
        let bench = try #require(try exercises(id, pushA).first { $0.exercise.usesWeight })
        #expect(bench.sets.allSatisfy { $0.weightKg == 20 })
    }

    @Test func startingTheSameDayAgainCarriesOn() throws {
        let first = try start(pushA)
        #expect(try start(pushA) == first)
        #expect(try start(pushA, on: Self.today + 1) != first)
    }

    @Test func aWorkoutFromYesterdayIsStillGoing() throws {
        let id = try start(pushA, on: Self.today - 1)
        let active = try database.read { db in try Sessions.active(db, today: Self.today) }
        #expect(active?.id == id)
        #expect(active?.dayName == "Push A")
        let tooOld = try database.read { db in try Sessions.active(db, today: Self.today + 1) }
        #expect(tooOld == nil)
    }

    @Test func workoutListsTheDaysExercisesInOrder() throws {
        let id = try start(pushA)
        let list = try exercises(id, pushA)
        #expect(list.map(\.exercise.name) == pushA.exercises.map(\.exercise.name))
        #expect(list.allSatisfy { $0.sets.count == 3 && $0.sets.allSatisfy { !$0.isDone && !$0.isAdded } })
    }

    @Test func addedWarmupsGoFirst() throws {
        let id = try start(pushA)
        let exerciseID = pushA.exercises[0].exercise.id
        let warmup = try database.write { db in
            try Sessions.addSet(db, sessionID: id, exerciseID: exerciseID, set: SetDraft(reps: 15, weightKg: 10, type: .warmup))
        }
        let first = try #require(try exercises(id, pushA).first)
        #expect(first.sets.map(\.id).first == warmup)
        #expect(first.sets.map(\.type) == [.warmup, .standard, .standard, .standard])
        #expect(first.sets.first?.isAdded == true)
    }

    @Test func changingASetToAWarmupMovesIt() throws {
        let id = try start(pushA)
        var last = try #require(try exercises(id, pushA).first?.sets.last)
        last.type = .warmup
        try database.write { db in try Sessions.update(db, set: last) }
        let sets = try #require(try exercises(id, pushA).first?.sets)
        #expect(sets.first?.id == last.id)
        #expect(sets.map(\.type) == [.warmup, .standard, .standard])
    }

    @Test func finishingTakesWhatWasDoneIntoThePlan() throws {
        let id = try start(pushA)
        var set = try #require(try exercises(id, pushA).first?.sets.first)
        set.reps = 8
        set.weightKg = 22.5
        set.restSeconds = 120
        try database.write { db in
            try Sessions.update(db, set: set)
            try Sessions.setDone(db, setID: set.id, isDone: true)
            try Sessions.finish(db, sessionID: id, mode: .keepSkipped, addNewSets: false, now: Self.now + 60_000)
        }
        let planned = try #require(try plannedSets(pushA).first?.sets.first)
        #expect(planned.reps == 8)
        #expect(planned.weightKg == 22.5)
        #expect(planned.restSeconds == 120)

        let session = try #require(try database.read { db in try Row.fetchOne(db, sql: "SELECT * FROM sessions WHERE id = ?", arguments: [id]) })
        #expect(session["isFinished"] as Bool == true)
        #expect(session["finishedAt"] as Int64? == Self.now + 60_000)
        // Keep as skipped: the sets that weren't done stay, not done.
        let rows = try sets(id)
        #expect(rows.count == 15)
        #expect(rows.filter { $0["isCompleted"] as Bool }.count == 1)
    }

    @Test func lastTimeIsTheNewestFinishedWorkoutOfAnyDay() throws {
        let bench = pushA.exercises[0].exercise
        let older = try start(pushA, on: Self.today - 7)
        var set = try #require(try exercises(older, pushA).first?.sets.first)
        set.reps = 8
        set.weightKg = 80
        try database.write { db in
            try Sessions.update(db, set: set)
            try Sessions.setDone(db, setID: set.id, isDone: true)
            try Sessions.finish(db, sessionID: older, mode: .keepSkipped, addNewSets: false, now: Self.now)
        }
        // Bench again since, in an empty workout, after a warm-up.
        let dayless = try database.write { db in try Sessions.startEmpty(db, today: Self.today - 3, now: Self.now) }
        try database.write { db in
            for draft in [SetDraft(reps: 12, weightKg: 40, type: .warmup), SetDraft(reps: 8, weightKg: 82.5), SetDraft(reps: 7, weightKg: 82.5)] {
                let id = try Sessions.addSet(db, sessionID: dayless, exerciseID: bench.id, set: draft)
                try Sessions.setDone(db, setID: id, isDone: true)
            }
            try Sessions.finish(db, sessionID: dayless, mode: .keepSkipped, addNewSets: false, now: Self.now)
        }

        // Today's workout isn't its own last time, and the day's other exercises weren't done before.
        let today = try start(pushA)
        let last = try database.read { db in
            try Exercises.lastTimes(db, exerciseIDs: pushA.exercises.map(\.exercise.id), sessionID: today)
        }
        #expect(Array(last.keys) == [bench.id])
        let found = try #require(last[bench.id])
        #expect(found.id == dayless)
        #expect(found.date == Self.today - 3)
        #expect(found.dayName == nil)
        // With the warm-up.
        #expect(found.sets == [SetDraft(reps: 12, weightKg: 40, type: .warmup), SetDraft(reps: 8, weightKg: 82.5),
                               SetDraft(reps: 7, weightKg: 82.5)])

        let before = try database.read { db in try Exercises.lastTimes(db, exerciseIDs: [bench.id], sessionID: dayless) }
        #expect(before[bench.id]?.id == older)
        #expect(before[bench.id]?.dayName == "Push A")
        #expect(before[bench.id]?.sets == [SetDraft(reps: 8, weightKg: 80)])
    }

    @Test func removeFromPlanDropsWhatWasntDone() throws {
        let id = try start(pushA)
        let list = try exercises(id, pushA)
        try database.write { db in
            // Everything of the first exercise done, nothing of the others.
            for set in list[0].sets {
                try Sessions.setDone(db, setID: set.id, isDone: true)
            }
            try Sessions.finish(db, sessionID: id, mode: .removeFromPlan, addNewSets: false, now: Self.now)
        }
        let day = try plannedSets(pushA)
        #expect(day.map(\.exercise.name) == ["Incline Bench"])
        #expect(try sets(id).count == 3)
    }

    @Test func discardModeRemovesAWorkoutWithNothingDone() throws {
        let id = try start(pushA)
        try database.write { db in
            try Sessions.finish(db, sessionID: id, mode: .discard, addNewSets: false, now: Self.now)
        }
        let session = try database.read { db in try Sessions.session(db, id: id) }
        #expect(session == nil)
        #expect(try plannedSets(pushA).flatMap(\.sets).count == 15)
    }

    @Test func addedSetsCanJoinTheDay() throws {
        let id = try start(pushA)
        let firstExercise = pushA.exercises[0].exercise.id
        // Face Pulls, from Pull A, isn't in Push A yet.
        let facePulls = try #require(pullA.exercises.first { $0.exercise.name == "Face Pulls" }?.exercise.id)
        try database.write { db in
            let extra = try Sessions.addSet(db, sessionID: id, exerciseID: firstExercise, set: SetDraft(reps: 6, weightKg: 25, type: .failure))
            let other = try Sessions.addSet(db, sessionID: id, exerciseID: facePulls, set: SetDraft(reps: 15, weightKg: 12.5, restSeconds: 60))
            try Sessions.setDone(db, setID: extra, isDone: true)
            try Sessions.setDone(db, setID: other, isDone: true)
            try Sessions.finish(db, sessionID: id, mode: .keepSkipped, addNewSets: true, now: Self.now)
        }
        let day = try plannedSets(pushA)
        #expect(day[0].sets.count == 4)
        #expect(day[0].sets.last?.type == .failure)
        #expect(day[0].sets.last?.reps == 6)
        #expect(day.last?.exercise.name == "Face Pulls")
        #expect(day.last?.sets.map(\.restSeconds) == [60])
        // The added sets now point at the plan's new sets.
        let unlinked = try database.read { db in
            try Int.fetchOne(db, sql: "SELECT COUNT(*) FROM sets WHERE sessionId = ? AND isCompleted = 1 AND routineSetId IS NULL", arguments: [id])
        }
        #expect(unlinked == 0)
    }

    @Test func onlyThisWorkoutLeavesTheDayAlone() throws {
        let id = try start(pushA)
        try database.write { db in
            let extra = try Sessions.addSet(db, sessionID: id, exerciseID: pushA.exercises[0].exercise.id, set: SetDraft(reps: 6, weightKg: 25))
            try Sessions.setDone(db, setID: extra, isDone: true)
            try Sessions.finish(db, sessionID: id, mode: .keepSkipped, addNewSets: false, now: Self.now)
        }
        #expect(try plannedSets(pushA)[0].sets.count == 3)
    }

    @Test func discardRemovesTheWorkoutButNotThePlan() throws {
        let id = try start(pushA)
        let setID = try #require(try sets(id).first?["id"] as Int64?)
        try database.write { db in
            try Sessions.setDone(db, setID: setID, isDone: true)
            try Sessions.discard(db, sessionID: id)
        }
        #expect(try sets(id).isEmpty)
        #expect(try database.read { db in try Sessions.session(db, id: id) } == nil)
        #expect(try plannedSets(pushA).flatMap(\.sets).count == 15)
    }

    @Test func upNextIsTheDayAfterTheLastOneDone() throws {
        func dayAfter(_ lastDayID: Int64?) throws -> String? {
            let id = try database.read { db in try Plans.dayAfter(db, planID: plan.id, lastDayID: lastDayID) }
            return plan.days.first { $0.id == id }?.name
        }
        #expect(try dayAfter(nil) == "Push A")
        #expect(try dayAfter(plan.days[1].id) == "Legs")
        #expect(try dayAfter(plan.days[4].id) == "Push A")

        let id = try start(pullA)
        // A workout with nothing done doesn't count.
        #expect(try database.read { db in try Sessions.lastDoneDayID(db) } == nil)
        let setID = try #require(try sets(id).first?["id"] as Int64?)
        try database.write { db in try Sessions.setDone(db, setID: setID, isDone: true) }
        #expect(try database.read { db in try Sessions.lastDoneDayID(db) } == pullA.id)
    }

    @Test func newSetsCopyThePlanWhenTheWorkoutHasNone() throws {
        let exercise = pushA.exercises[1].exercise.id
        let like = try database.read { db in try Sessions.lastKnownSet(db, exerciseID: exercise, dayID: pushA.id) }
        #expect(like?.reps == 12)
        #expect(like?.weightKg == 20)
        let unknown = try database.read { db in try Sessions.lastKnownSet(db, exerciseID: 75, dayID: pushA.id) }
        #expect(unknown == nil)
    }
}

/// The app's model on top of the database: what Today shows and what Finish does.
@MainActor
struct AppModelTests {
    let model: AppModel

    init() throws {
        model = AppModel.testing(try KitaeDatabase.followingStarterPlan())
    }

    @Test func todayOffersTheFirstDayAtFirst() {
        #expect(model.currentPlan?.name == "Push Pull Leg")
        #expect(model.selectedDay?.name == "Push A")
        #expect(model.hasDoneSets == false)
        #expect(model.workout == nil)
    }

    @Test func aNewDatabaseAsksForAPlan() throws {
        let fresh = AppModel.testing(try KitaeDatabase.temporary())
        #expect(fresh.currentPlan == nil)
        #expect(fresh.selectedDay == nil)
        #expect(fresh.plans.map(\.name) == ["Push Pull Leg"])
        #expect(fresh.isChoosingPlan == false)
        fresh.askForPlanIfNeeded()
        #expect(fresh.isChoosingPlan)
        fresh.selectPlan(fresh.plans[0].id)
        #expect(fresh.isChoosingPlan == false)
        #expect(fresh.selectedDay?.name == "Push A")

        // With a plan, nothing opens by itself.
        model.askForPlanIfNeeded()
        #expect(model.isChoosingPlan == false)
    }

    @Test func finishingMovesOnToTheNextDay() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        #expect(model.isWorkoutPresented)
        #expect(workout.dayName == "Push A")
        #expect(workout.setCount == 15)

        let first = try #require(workout.exercises.first?.sets.first)
        workout.toggleDone(first.id)
        #expect(workout.doneCount == 1)
        #expect(workout.rest.isActive)

        model.finishWorkout(.keepSkipped, addNewSets: false)
        #expect(model.workout == nil)
        #expect(model.isWorkoutPresented == false)
        #expect(model.hasDoneSets)
        #expect(model.selectedDay?.name == "Pull A")
    }

    @Test func anEmptyWorkoutNeedsNoPlan() throws {
        let fresh = AppModel.testing(try KitaeDatabase.temporary())
        #expect(fresh.currentPlan == nil)
        fresh.startEmptyWorkout()
        let workout = try #require(fresh.workout)
        #expect(fresh.isWorkoutPresented)
        #expect(workout.dayID == nil)
        #expect(workout.planID == nil)
        #expect(workout.dayName == "Workout")
        #expect(workout.exercises.isEmpty)

        let exercise = try #require(try fresh.database.read { db in try Exercises.all(db) }.first)
        // Never done, it starts with three sets, and + adds a fourth.
        workout.addExercise(exercise.id)
        workout.addSet(to: exercise.id)
        #expect(workout.exercises.map(\.id) == [exercise.id])
        #expect(workout.setCount == 4)
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        // With no day, there's nothing to add the new sets to, so Finish only asks about the others.
        #expect(workout.addedDoneCount == 0)
        #expect(FinishQuestion.first(for: workout, startingAnotherDay: false) == .unfinished(3))

        fresh.finishWorkout(.discard, addNewSets: false)
        #expect(fresh.workout == nil)
        #expect(fresh.hasDoneSets)
        #expect(fresh.currentPlan == nil)
    }

    @Test func finishingAnEmptyWorkoutAsksFirst() throws {
        model.startEmptyWorkout()
        let workout = try #require(model.workout)
        // With nothing in it, finishing discards it.
        #expect(FinishQuestion.first(for: workout, startingAnotherDay: false) == .nothingAdded)

        let exercise = try #require(model.selectedDay?.exercises.first?.exercise)
        workout.addExercise(exercise.id)
        for set in workout.exercises.flatMap(\.sets) {
            workout.toggleDone(set.id)
        }
        #expect(workout.notDoneCount == 0)
        // Every set is done, but more could be added, so Finish makes sure.
        #expect(FinishQuestion.first(for: workout, startingAnotherDay: false) == .confirm)
        #expect(FinishQuestion.first(for: workout, startingAnotherDay: true) == .confirm)

        model.finishWorkout(.keepSkipped, addNewSets: false)
        #expect(model.workout == nil)
    }

    @Test func aDayWithEverySetDoneFinishesWithoutAsking() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        for set in workout.exercises.flatMap(\.sets) where !set.isDone {
            workout.toggleDone(set.id)
        }
        #expect(workout.notDoneCount == 0)
        #expect(FinishQuestion.first(for: workout, startingAnotherDay: false) == nil)
    }

    @Test func anExerciseAddedToAWorkoutCanBeTakenOut() throws {
        model.startEmptyWorkout()
        let workout = try #require(model.workout)
        let ids = try #require(model.selectedDay?.exercises.prefix(2).map(\.exercise.id))
        try #require(ids.count == 2)
        workout.addExercise(ids[0])
        workout.addExercise(ids[1])
        workout.addSet(to: ids[0])
        let added = workout.exercises.filter { !$0.isInDay }.count
        #expect(added == 2)

        workout.removeExercise(ids[0])
        #expect(workout.exercises.map(\.id) == [ids[1]])
        // Never done, the one left has three sets.
        #expect(workout.setCount == 3)
    }

    @Test func aReplacedExerciseStaysOutOfThePlanForThisWorkoutOnly() throws {
        let day = try #require(model.selectedDay)
        let bench = try #require(day.exercises.first?.exercise)
        let pullA = try #require(model.currentPlan?.days[1])
        let other = try #require(pullA.exercises.map(\.exercise).first { pulled in !day.exercises.contains { $0.exercise.id == pulled.id } })
        model.startWorkout(day)
        let workout = try #require(model.workout)
        workout.replace(bench.id, with: other.id)

        // It takes the bench's place and its three sets.
        let swapped = try #require(workout.exercises.first)
        #expect(swapped.id == other.id)
        #expect(swapped.replaces == bench.id)
        #expect(swapped.isInDay == false)
        #expect(swapped.sets.count == 3)
        #expect(workout.setCount == 15)
        workout.toggleDone(try #require(swapped.sets.first?.id))
        #expect(workout.addedDoneCount == 1)
        #expect(workout.hasDoneSwaps)

        model.finishWorkout(.keepSkipped, addNewSets: false)
        #expect(model.currentPlan?.days[0].exercises.first?.exercise.id == bench.id)
        #expect(model.currentPlan?.days[0].setCount == day.setCount)
    }

    @Test func aReplacedExerciseAddedToTheDayTakesItsPlace() throws {
        let day = try #require(model.selectedDay)
        let bench = try #require(day.exercises.first?.exercise)
        let pullA = try #require(model.currentPlan?.days[1])
        let other = try #require(pullA.exercises.map(\.exercise).first { pulled in !day.exercises.contains { $0.exercise.id == pulled.id } })
        model.startWorkout(day)
        let workout = try #require(model.workout)
        workout.replace(bench.id, with: other.id)
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        #expect(FinishQuestion.first(for: workout, startingAnotherDay: false) == .unfinished(14))

        model.finishWorkout(.keepSkipped, addNewSets: true)
        let pushA = try #require(model.currentPlan?.days[0])
        #expect(pushA.exercises.map(\.exercise.id) == [other.id] + day.exercises.dropFirst().map(\.exercise.id))
        #expect(pushA.exercises.first?.sets.count == 1)
    }

    @Test func aSkippedExerciseWaitsForFinish() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        let last = try #require(workout.exercises.last)
        workout.setSkipped(last.id, true)
        #expect(workout.skipped == [last.id])
        for set in workout.exercises.dropLast().flatMap(\.sets) {
            workout.toggleDone(set.id)
        }
        // Nothing is next, but its sets are still there for Finish to keep as skipped.
        #expect(workout.nextSet == nil)
        #expect(workout.notDoneCount == last.sets.count)
        #expect(FinishQuestion.first(for: workout, startingAnotherDay: false) == .unfinished(last.sets.count))

        // Adding a set to it brings it back.
        workout.addSet(to: last.id)
        #expect(workout.skipped.isEmpty)
        #expect(workout.nextSet?.exercise.id == last.id)
    }

    @Test func aWorkoutKnowsWhatEachExerciseWasLastTime() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let first = try #require(model.workout)
        #expect(first.lastTimes.isEmpty)
        let bench = try #require(first.exercises.first)
        for set in bench.sets {
            first.update(set.id) { changed in
                changed.reps = 8
                changed.weightKg = 80
            }
            first.toggleDone(set.id)
        }
        model.finishWorkout(.keepSkipped, addNewSets: false)

        // The next workout has none until bench joins it, as it would on another day.
        model.startEmptyWorkout()
        let next = try #require(model.workout)
        #expect(next.lastTimes.isEmpty)
        next.addExercise(bench.id)
        let last = try #require(next.lastTimes[bench.id])
        #expect(last.sets.count == 3)
        // Each set shows its own, and a set more than last time shows none.
        next.addSet(to: bench.id)
        let sets = try #require(next.exercises.first { $0.id == bench.id }?.sets)
        let shown = lastTimeSets(for: sets.map(\.type), in: last.sets)
        try #require(shown.count == 4)
        #expect(shown.prefix(3).allSatisfy { $0?.reps == 8 && $0?.weightKg == 80 })
        #expect(shown[3] == nil)
        let point = WeightFormatter(unit: .kilograms, decimals: .point)
        #expect(point.lastSet(shown[0], isIsometric: false, usesWeight: true) == "8 × 80.0 kg")
        #expect(point.lastSet(shown[3], isIsometric: false, usesWeight: true) == "--")
        // Changing this workout's sets leaves last time as it was.
        next.toggleDone(try #require(next.exercises.first?.sets.first?.id))
        #expect(next.lastTimes[bench.id] == last)
    }

    @Test func aDaysExercisesStayInItsWorkout() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        let ofDay = workout.exercises.filter { $0.isInDay }.count
        #expect(ofDay > 0)
        #expect(ofDay == workout.exercises.count)
    }

    @Test func anEmptyWorkoutLeavesThePlanAsItIs() throws {
        let day = try #require(model.selectedDay)
        model.startEmptyWorkout()
        let workout = try #require(model.workout)
        // Starting another empty workout, or a day, while it's going starts nothing new.
        model.startEmptyWorkout()
        model.startWorkout(day)
        #expect(model.workout === workout)

        let exercise = try #require(day.exercises.first?.exercise)
        workout.addExercise(exercise.id)
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        model.finishWorkout(.keepSkipped, addNewSets: true)
        #expect(model.workout == nil)
        #expect(model.hasDoneSets)
        #expect(model.selectedDay?.name == "Push A")
        #expect(model.selectedDay?.setCount == day.setCount)
    }

    @Test func aWorkoutInProgressComesBackAfterARestart() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        workout.update(try #require(workout.exercises.first?.sets.first?.id)) { $0.weightKg = 18.75 }

        let reopened = AppModel.testing(model.database)
        let restored = try #require(reopened.workout)
        #expect(restored.id == workout.id)
        #expect(restored.exercises.first?.sets.first?.weightKg == 18.75)
        #expect(reopened.selectedDay?.id == day.id)
    }

    @Test func addingASetCopiesTheLastOne() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        let exercise = try #require(workout.exercises.first)
        workout.update(try #require(exercise.sets.last?.id)) { $0.reps = 7 }
        workout.addSet(to: exercise.id)
        let sets = try #require(workout.exercises.first?.sets)
        #expect(sets.count == 4)
        #expect(sets.last?.reps == 7)
        #expect(sets.last?.isAdded == true)
        #expect(workout.addedDoneCount == 0)
        workout.toggleDone(try #require(sets.last?.id))
        #expect(workout.addedDoneCount == 1)
    }

    @Test func tickingANewBestMarksItsSet() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let first = try #require(model.workout)
        let done = try #require(first.exercises.first?.sets.first)
        first.toggleDone(done.id)
        // The first time there's nothing to beat.
        #expect(first.bestSetIDs.isEmpty)
        model.finishWorkout(.keepSkipped, addNewSets: false, showsSummary: false)

        model.startWorkout(day)
        let second = try #require(model.workout)
        let sets = try #require(second.exercises.first?.sets)
        second.update(sets[0].id) { $0.weightKg = done.weightKg + 2.5 }
        second.update(sets[1].id) { $0.weightKg = done.weightKg - 2.5 }
        // Not until it's ticked.
        #expect(second.bestSetIDs.isEmpty)
        second.toggleDone(sets[0].id)
        second.toggleDone(sets[1].id)
        #expect(second.bestSetIDs == [sets[0].id])
        #expect(second.bestsReached == 1)
        // Unticking it takes the mark away, with no tap.
        second.toggleDone(sets[0].id)
        #expect(second.bestSetIDs.isEmpty)
        #expect(second.bestsReached == 1)
    }

    @Test func theLastSetDoesntStartARest() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        let all = workout.exercises.flatMap(\.sets)
        for set in all.dropLast() {
            workout.toggleDone(set.id)
        }
        workout.skipRest()
        workout.toggleDone(try #require(all.last?.id))
        #expect(workout.notDoneCount == 0)
        #expect(workout.rest.isActive == false)
    }

    @Test func aDeletedSetCanBePutBack() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        let set = try #require(workout.exercises.first?.sets[1])
        workout.update(set.id) { $0.reps = 6; $0.weightKg = 27.5; $0.type = .failure; $0.restSeconds = 75 }
        workout.toggleDone(set.id)
        let before = try #require(workout.exercises.first?.sets)

        workout.deleteSet(set.id)
        #expect(workout.exercises.first?.sets.map(\.id) == before.map(\.id).filter { $0 != set.id })
        let deleted = try #require(workout.deleted)
        workout.undoDelete()
        #expect(workout.deleted == nil)
        // The same set, values, done state and place.
        #expect(workout.exercises.first?.sets == before)

        // An older deletion's seconds running out leave a newer one's Undo.
        workout.deleteSet(set.id)
        workout.forgetDeleted(deleted.id)
        let newer = try #require(workout.deleted)
        workout.forgetDeleted(newer.id)
        #expect(workout.deleted == nil)
    }

    @Test func untickingTheSetThatStartedTheRestEndsIt() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        let sets = try #require(workout.exercises.first?.sets)
        workout.toggleDone(sets[0].id)
        #expect(workout.rest.isActive)
        workout.toggleDone(sets[0].id)
        #expect(workout.doneCount == 0)
        #expect(workout.rest.isActive == false)

        // Unticking an earlier set leaves the rest a later tick started.
        workout.toggleDone(sets[0].id)
        workout.toggleDone(sets[1].id)
        workout.toggleDone(sets[0].id)
        #expect(workout.rest.isActive)
        workout.toggleDone(sets[1].id)
        #expect(workout.rest.isActive == false)
    }

    @Test func allRemainingGivesTheWeightToTheSetsStillToDo() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        let exerciseID = try #require(workout.exercises.first?.id)
        let sets = try #require(workout.exercises.first?.sets)
        workout.toggleDone(sets[1].id)
        workout.update(sets[0].id) { $0.weightKg = 30 }
        #expect(workout.remainingLike(sets[0].id).map(\.id) == [sets[2].id])

        workout.copyWeightToRemaining(sets[0].id)
        let after = try #require(workout.exercises.first { $0.id == exerciseID }?.sets)
        // The done set keeps what was lifted.
        #expect(after.map(\.weightKg) == [30, sets[1].weightKg, 30])
        #expect(workout.remainingLike(sets[0].id).allSatisfy { $0.weightKg == 30 })
    }

    @Test func discardingKeepsTheSameDayUpNext() throws {
        let day = try #require(model.selectedDay)
        model.startWorkout(day)
        let workout = try #require(model.workout)
        workout.toggleDone(try #require(workout.exercises.first?.sets.first?.id))
        model.discardWorkout()
        #expect(model.workout == nil)
        #expect(model.hasDoneSets == false)
        #expect(model.selectedDay?.id == day.id)
    }

    @Test func pickingAnotherPlanStartsFromItsFirstDay() throws {
        let id = try model.database.write { db in
            try db.execute(sql: "INSERT INTO plans (name) VALUES ('Upper Lower')")
            let planID = db.lastInsertedRowID
            try db.execute(sql: "INSERT INTO routines (planId, name, position) VALUES (?, 'Upper', 0)", arguments: [planID])
            return planID
        }
        model.selectPlan(id)
        #expect(model.currentPlan?.name == "Upper Lower")
        #expect(model.selectedDay?.name == "Upper")
        #expect(model.plans.map(\.name) == ["Push Pull Leg", "Upper Lower"])
    }
}
