// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import KitaeCore

/// How Finish treats the sets that weren't done. Kitae for Android's `FinishMode`.
nonisolated enum FinishMode: Sendable {
    /// They stay in the workout as not done, and the plan stays the same.
    case keepSkipped
    /// They're removed from the workout and from the day's plan, along with exercises that
    /// had nothing done.
    case removeFromPlan
    /// They're removed from this workout only.
    case discard
}

/// A workout that hasn't been finished.
nonisolated struct ActiveSession: Hashable, Sendable {
    var id: Int64
    var planID: Int64?
    var dayID: Int64?
    var dayName: String?
    var startedAt: Int64?
    var date: Int
    /// Whether it's over, for a workout read by its id (`Sessions.session`).
    var isFinished: Bool
}

/// What finishing a workout left open for two hours did (`Workouts.finishIdle`).
nonisolated enum IdleEnding: Sendable {
    /// It was finished, as Finish does without asking.
    case finished
    /// Nothing was done in it, so it was discarded, as Finish discards one.
    case discarded
    /// It was already finished or deleted, so nothing changed.
    case gone
}

/// Workouts and their sets, read and written the way Kitae for Android does (its
/// `SessionDao`, `SetsDao` and `LocalSessionRepo`). A workout is a session in the database.
nonisolated enum Sessions {
    /// Reps in reserve, which Kitae for Android stores with each set but doesn't ask for yet.
    static let defaultRir = 2

    // MARK: Starting

    /// Starts a workout of a day, with the day's planned sets not done yet. A workout of the
    /// same day that was started today and not finished carries on instead.
    static func start(_ db: Database, dayID: Int64, today: Int, now: Int64) throws -> Int64 {
        try db.core.startWorkout(dayId: dayID, today: Int64(today), now: now)
    }

    /// Starts an empty workout, without a day or plan, for exercises added as it goes. One that
    /// was started today without a day and not finished carries on instead.
    static func startEmpty(_ db: Database, today: Int, now: Int64) throws -> Int64 {
        try db.core.startEmptyWorkout(today: Int64(today), now: now)
    }

    // MARK: Reading

    /// The newest workout that isn't finished, if it was started today or yesterday, so a
    /// workout that went past midnight still counts.
    static func active(_ db: Database, today: Int) throws -> ActiveSession? {
        try db.core.activeWorkout(today: Int64(today)).map { ActiveSession($0) }
    }

    static func session(_ db: Database, id: Int64) throws -> ActiveSession? {
        try db.core.workout(id: id).map { ActiveSession($0) }
    }

    /// The day of the newest workout that had something done.
    static func lastDoneDayID(_ db: Database) throws -> Int64? {
        try db.core.lastDoneDayId()?.int64Value
    }

    /// Whether any set was ever done, so Today can tell a first workout apart.
    static func hasDoneSets(_ db: Database) throws -> Bool {
        try db.core.hasDoneSets()
    }

    /// A workout's exercises and sets. While it's going on, the day's exercises come first in
    /// the plan's order, even ones without sets, then any others in the order they were added.
    static func exercises(_ db: Database, sessionID: Int64, dayID: Int64?) throws -> [WorkoutExercise] {
        try db.core.workoutExercises(workoutId: sessionID, dayId: dayID?.kotlin).map { WorkoutExercise($0) }
    }

    /// The same sets as the shared module counts them, for the workout in progress. `dayID` is
    /// the workout's day, nil if it was deleted, and `skipped` the exercises skipped in it.
    static func progress(_ db: Database, sessionID: Int64, dayID: Int64?,
                         skipped: Set<Int64> = []) throws -> KitaeCore.WorkoutProgress {
        try db.core.workoutProgress(workoutId: sessionID, dayId: dayID?.kotlin, skipped: skipped.sorted().map(\.kotlin))
    }

    /// The done sets to mark "New best", from the workout's `exercises` as its screen has them:
    /// the ones Finish will list for their exercise's heaviest set (least help on an assisted
    /// machine) or estimated one-rep max (`NewBest.bestSetIds`).
    static func bestSetIDs(_ db: Database, sessionID: Int64, exercises: [KitaeCore.WorkoutExercise]) throws -> Set<Int64> {
        Set(int64s(try db.core.workoutBestSetIds(workoutId: sessionID, exercises: exercises)))
    }

    /// A workout's done sets, for its energy.
    static func doneSets(_ db: Database, sessionID: Int64) throws -> [DoneSet] {
        try db.core.workoutDoneSets(workoutId: sessionID).map { DoneSet($0) }
    }

    /// What a new set of an exercise starts as when there's nothing to copy in the workout:
    /// the day's last planned set, or the last set ever done, or nil.
    static func lastKnownSet(_ db: Database, exerciseID: Int64, dayID: Int64?) throws -> SetDraft? {
        try db.core.lastKnownSet(exerciseId: exerciseID, dayId: dayID?.kotlin).map { SetDraft($0) }
    }

    // MARK: Changing sets

    static func setDone(_ db: Database, setID: Int64, isDone: Bool) throws {
        try db.core.setDone(setId: setID, isDone: isDone)
    }

    /// Saves a set's reps, weight, type and rest, keeping its exercise's warm-ups first.
    static func update(_ db: Database, set: WorkoutSet) throws {
        let draft = SetDraft(reps: set.reps, weightKg: set.weightKg, type: set.type, restSeconds: set.restSeconds)
        try db.core.updateSet(setId: set.id, set: draft.core)
    }

    /// Adds a set that isn't done yet after the workout's other sets, without weight if the
    /// exercise doesn't use any. Returns its id.
    @discardableResult
    static func addSet(_ db: Database, sessionID: Int64, exerciseID: Int64, set: SetDraft) throws -> Int64 {
        try db.core.addSet(workoutId: sessionID, exerciseId: exerciseID, set: set.core)
    }

    /// Adds a set like the exercise's last one in the workout, not done yet, as its + does, and
    /// returns its id. A warm-up is followed by a standard set. With no set to copy, it's like the
    /// day's planned sets or the last time the exercise was done, or 12 reps of `defaultWeightKg`.
    @discardableResult
    static func addSetLikeLast(_ db: Database, sessionID: Int64, exerciseID: Int64, dayID: Int64?,
                               defaultWeightKg: Double) throws -> Int64 {
        try db.core.addSetLikeLast(workoutId: sessionID, exerciseId: exerciseID, dayId: dayID?.kotlin,
                                   defaultWeightKg: defaultWeightKg)
    }

    /// Adds an exercise to the workout with the sets done the last time it was trained, not done
    /// yet, as the plan editor starts it (`suggestedSets`). Never done, it gets three like the day's
    /// planned sets of it, or of 12 reps of `defaultWeightKg`. Returns the new sets' ids.
    @discardableResult
    static func addExercise(_ db: Database, sessionID: Int64, exerciseID: Int64, dayID: Int64?,
                            defaultWeightKg: Double) throws -> [Int64] {
        int64s(try db.core.addWorkoutExercise(workoutId: sessionID, exerciseId: exerciseID, dayId: dayID?.kotlin,
                                              defaultWeightKg: defaultWeightKg))
    }

    /// Swaps an exercise for another in this workout only, as its ⋯ › Replace does: the new one
    /// takes the sets left to do, with their types and planned sets, and its own last values. The
    /// old one's done sets stay, and Finish asks whether the swap joins the day.
    static func replaceExercise(_ db: Database, sessionID: Int64, exerciseID: Int64, with replacementID: Int64,
                                dayID: Int64?, defaultWeightKg: Double) throws {
        try db.core.replaceWorkoutExercise(workoutId: sessionID, exerciseId: exerciseID, replacementId: replacementID,
                                           dayId: dayID?.kotlin, defaultWeightKg: defaultWeightKg)
    }

    static func deleteSet(_ db: Database, setID: Int64) throws {
        try db.core.deleteSet(setId: setID)
    }

    /// Deletes a set, as swiping it away does, and returns it as it was so `restoreSet` can put
    /// it back. nil when there's no such set.
    static func takeSet(_ db: Database, setID: Int64) throws -> KitaeCore.WorkoutSet? {
        try db.core.takeSet(setId: setID)
    }

    /// Gives a set's weight to its exercise's undone sets of its type after it, as "All remaining"
    /// does, and returns how many changed. Done sets and warm-ups keep theirs.
    @discardableResult
    static func copyWeightToRemaining(_ db: Database, setID: Int64) throws -> Int {
        Int(try db.core.doCopyWeightToRemaining(setId: setID))
    }

    /// Puts back a set `takeSet` deleted, with its id, place, values and done state, as Undo
    /// does. False, changing nothing, once the workout is finished or the set is back already.
    @discardableResult
    static func restoreSet(_ db: Database, set: KitaeCore.WorkoutSet) throws -> Bool {
        try db.core.restoreSet(set: set)
    }

    /// Takes an exercise that isn't one of the day's out of the workout, with its sets.
    static func removeExercise(_ db: Database, sessionID: Int64, exerciseID: Int64) throws {
        try db.core.removeWorkoutExercise(workoutId: sessionID, exerciseId: exerciseID)
    }

    // MARK: Finishing

    /// Finishes a workout: what was done goes back into the day's plan, and the sets that
    /// weren't done are kept or removed as `mode` says. A workout left with no sets is removed.
    static func finish(_ db: Database, sessionID: Int64, mode: FinishMode, addNewSets: Bool, now: Int64) throws {
        let name = switch mode {
        case .keepSkipped: "KeepSkipped"
        case .removeFromPlan: "RemoveFromPlan"
        case .discard: "Discard"
        }
        try db.core.finishWorkout(workoutId: sessionID, mode: name, addNewSets: addNewSets, now: now)
    }

    /// Finishes a workout left open for two hours as Finish does without asking, ending it at
    /// `endsAt`, its last change, rather than now. One with nothing done is discarded.
    static func finishIdle(_ db: Database, sessionID: Int64, endsAt: Int64) throws -> IdleEnding {
        let ending = try db.core.finishIdleWorkout(workoutId: sessionID, endsAt: endsAt)
        switch ending.name {
        case "Finished": return .finished
        case "Discarded": return .discarded
        default: return .gone
        }
    }

    /// Removes a workout and all its sets. The plan stays as it was.
    static func discard(_ db: Database, sessionID: Int64) throws {
        try db.core.discardWorkout(workoutId: sessionID)
    }

    // MARK: Editing a finished workout

    /// Adds a done set to a finished workout, like the exercise's last one in it, and returns
    /// its id. A set added to a past workout is one that was done.
    @discardableResult
    static func addDoneSetLikeLast(_ db: Database, sessionID: Int64, exerciseID: Int64, dayID: Int64?,
                                   defaultWeightKg: Double) throws -> Int64 {
        try db.core.addDoneSetLikeLast(workoutId: sessionID, exerciseId: exerciseID, dayId: dayID?.kotlin,
                                       defaultWeightKg: defaultWeightKg)
    }

    /// Whether a finished workout is the latest of its day: no later workout of it has a set
    /// done. Only then can its corrections go back into the day's plan.
    static func isLatestOfDay(_ db: Database, sessionID: Int64) throws -> Bool {
        try db.core.isLatestOfDay(workoutId: sessionID)
    }

    /// Takes a finished workout's corrections into its day, as Finish does, with `addedSetIDs`,
    /// the sets added while editing, joining it. Changes nothing and returns false unless it's
    /// the latest workout of its day.
    @discardableResult
    static func applyEdits(_ db: Database, sessionID: Int64, addedSetIDs: [Int64]) throws -> Bool {
        try db.core.applyWorkoutEdits(workoutId: sessionID, addedSetIds: addedSetIDs.map(\.kotlin))
    }

    /// Ends editing a finished workout: one left with no sets is removed. Returns whether it's
    /// still there.
    static func endEditing(_ db: Database, sessionID: Int64) throws -> Bool {
        try db.core.endEditingWorkout(workoutId: sessionID)
    }
}
