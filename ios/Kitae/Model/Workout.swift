// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import KitaeCore
import Observation
import os

nonisolated struct WorkoutSet: Identifiable, Hashable, Sendable {
    var id: Int64
    var type: SetType
    var reps: Int
    var weightKg: Double
    var restSeconds: Int?
    var isDone = false
    /// Added during the workout rather than planned.
    var isAdded = false
}

nonisolated struct WorkoutExercise: Identifiable, Hashable, Sendable {
    /// The exercise's id: a workout lists each exercise once.
    var id: Int64
    var exercise: Exercise
    var sets: [WorkoutSet]
    /// One of the workout's day's, listed even without sets, rather than added during the
    /// workout. Only the others can be taken out of it; the day's can be skipped.
    var isInDay = false
    /// The day's exercise this one was swapped in for, until Finish settles whether the swap
    /// joins the day (`Workouts.replaceExercise`).
    var replaces: Int64?
}

/// A set just deleted from the workout, as it was, which Undo can put back for a few seconds.
struct DeletedSet: Identifiable {
    /// Counts up with each deletion, so a new one gets its own few seconds.
    let id: Int
    let set: KitaeCore.WorkoutSet
}

/// What the set rows, the keyboard's steps and a set's options change: the workout in progress
/// (`Workout`) or a past one being fixed (`PastWorkoutEditor`). Each change is saved straight
/// away. Kitae for Android passes the same changes to its `SetRow` as callbacks.
protocol SetEditing: AnyObject {
    var exercises: [WorkoutExercise] { get }
    /// Changes a set's reps, weight, type or rest.
    func update(_ id: WorkoutSet.ID, _ change: (inout WorkoutSet) -> Void)
    func deleteSet(_ id: WorkoutSet.ID)
}

extension SetEditing {
    func set(_ id: WorkoutSet.ID) -> WorkoutSet? {
        for exercise in exercises {
            if let found = exercise.sets.first(where: { $0.id == id }) { return found }
        }
        return nil
    }

    func exercise(containing setID: WorkoutSet.ID) -> WorkoutExercise? {
        exercises.first { $0.sets.contains { $0.id == setID } }
    }

    /// The field being typed in. The focus can stay on a field for good when its set is deleted,
    /// so one whose set is gone doesn't count.
    func typing(_ focus: SetField?) -> SetField? {
        switch focus {
        case .reps(let id)?, .weight(let id)?: set(id) == nil ? nil : focus
        case nil: nil
        }
    }
}

/// A workout in progress: the day's sets, which are done, and the rest timer.
///
/// Every change is saved straight away and the sets are read back, so the screen always
/// shows what's in the database.
@Observable
final class Workout: Identifiable, SetEditing {
    let id: Int64
    /// The plan this workout is from. nil if the plan was deleted.
    let planID: Int64?
    /// The plan's day this workout is of. nil if the day was deleted.
    let dayID: Int64?
    let dayName: String
    let startedAt: Date
    private(set) var exercises: [WorkoutExercise]
    /// What each exercise was the last time it was done, in another workout, by exercise. It's
    /// read when the workout opens and when an exercise joins it, not each time a set changes.
    private(set) var lastTimes: [Int64: ExerciseSession] = [:]
    /// The exercises `lastTimes` has been read for, done before or not.
    @ObservationIgnored private var lastTimesRead: Set<Int64> = []
    /// The day's exercises skipped with their ⋯. Their sets stay not done for Finish to keep as
    /// skipped, but nothing waits for them. Kept while Kamae runs, not in the database.
    private(set) var skipped: Set<Exercise.ID> = []
    /// The shared module's count of the same sets (`WorkoutProgress.kt`), read with them.
    @ObservationIgnored private var progress: KitaeCore.WorkoutProgress
    private(set) var rest = RestTimer()
    /// Goes up each time a rest starts, and each time one runs out, so the Lock Screen can
    /// tell a new rest apart and the screen can tap the phone.
    private(set) var restsStarted = 0
    private(set) var restsFinished = 0
    /// Goes up each time a change couldn't be saved, so the screen can say so.
    private(set) var saveProblems = 0
    /// The set deleted last, while Undo can still put it back.
    private(set) var deleted: DeletedSet?
    @ObservationIgnored private var deletions = 0
    /// The done sets that hold a new best so far, marked on their rows, as Finish will list
    /// them: each exercise's heaviest set, or least help, or estimated one-rep max.
    private(set) var bestSetIDs: Set<WorkoutSet.ID> = []
    /// Goes up each time ticking a set makes it a new best, so the screen can tap the phone.
    private(set) var bestsReached = 0
    /// The done sets the marks were worked out from, so typing in a set not done yet doesn't
    /// read every exercise's history again.
    @ObservationIgnored private var bestsFrom: [WorkoutSet]?
    var defaultRestSeconds: Int
    var defaultWeightKg: Double
    /// Called after every change, so the Lock Screen and alerts can follow.
    @ObservationIgnored var onChange: (() -> Void)?
    /// Called after a set is ticked, unticked, changed, added or deleted, so a workout left for
    /// two hours can be finished at that time (`IdleWorkout.kt`).
    @ObservationIgnored var onActivity: (() -> Void)?

    private let database: KitaeDatabase
    private let restStore: RestTimerStore
    @ObservationIgnored private var restEnd: Task<Void, Never>?
    /// The set whose tick started the rest that's going, so unticking it ends that rest. It isn't
    /// kept when Kitae closes, so after a relaunch an untick leaves the rest going.
    @ObservationIgnored private var restStartedBy: WorkoutSet.ID?

    private static let log = Logger(subsystem: "ca.gureet.kitae", category: "workout")

    /// The workout with this id, or nil if there isn't one. A rest that was going when
    /// Kitae was last closed carries on.
    init?(
        id: Int64,
        database: KitaeDatabase,
        restStore: RestTimerStore,
        defaultRestSeconds: Int,
        defaultWeightKg: Double
    ) throws {
        guard let session = try database.read({ db in try Sessions.session(db, id: id) }) else { return nil }
        self.id = id
        planID = session.planID
        dayID = session.dayID
        dayName = session.dayName ?? "Workout"
        startedAt = session.startedAt.map(Date.init(epochMilliseconds:)) ?? EpochDay.date(session.date)
        let progress = try database.read { db in try Sessions.progress(db, sessionID: id, dayID: session.dayID) }
        self.progress = progress
        exercises = progress.exercises.map { WorkoutExercise($0) }
        self.database = database
        self.restStore = restStore
        self.defaultRestSeconds = defaultRestSeconds
        self.defaultWeightKg = defaultWeightKg
        if let saved = restStore.load(workoutID: id, workoutStartedAt: startedAt, now: .now) {
            rest = saved
            scheduleRestEnd()
        }
        readLastTimes()
        readBests()
    }

    var setCount: Int { Int(progress.setCount) }
    var doneCount: Int { Int(progress.doneCount) }
    var notDoneCount: Int { Int(progress.notDoneCount) }
    /// Sets added during the workout and done, which Finish offers to add to the day. Those of
    /// an exercise swapped in count too.
    var addedDoneCount: Int { Int(progress.addedDoneCount) }
    /// Whether an exercise swapped in for one of the day's has a set done, so Finish says what
    /// adding it to the day does.
    var hasDoneSwaps: Bool { progress.hasDoneSwaps }

    /// The first set that isn't done yet, in the order of the screen.
    var nextSet: (exercise: Exercise, set: WorkoutSet)? {
        progress.nextSet.map { (Exercise($0.exercise), WorkoutSet($0.set)) }
    }

    /// Changes a set's reps, weight, type or rest.
    func update(_ id: WorkoutSet.ID, _ change: (inout WorkoutSet) -> Void) {
        guard let old = set(id) else { return }
        var new = old
        change(&new)
        guard new != old else { return }
        save { db in try Sessions.update(db, set: new) }
    }

    /// The sets "All remaining" gives this set's weight to (`WorkoutProgress.remainingLike`): its
    /// exercise's sets after it that aren't done and are of its type. None for a warm-up.
    func remainingLike(_ id: WorkoutSet.ID) -> [WorkoutSet] {
        progress.remainingLike(setId: id).map { WorkoutSet($0) }
    }

    /// Gives a set's weight to the sets `remainingLike` lists, as "All remaining" does.
    func copyWeightToRemaining(_ id: WorkoutSet.ID) {
        save { db in _ = try Sessions.copyWeightToRemaining(db, setID: id) }
    }

    /// Ticks a set off, or unticks it. Ticking starts the rest timer, unless it was the last set.
    /// Unticking the set whose tick started the rest that's going ends that rest, as a tick
    /// taken back (`WorkoutProgress.untickingEndsRest`). A tick that couldn't be saved leaves
    /// the rest as it was.
    func toggleDone(_ id: WorkoutSet.ID) {
        guard let set = set(id) else { return }
        if let exercise = exercise(containing: id) {
            skipped.remove(exercise.id)
        }
        let seconds = progress.restAfterTicking(setId: id, defaultRestSeconds: Int32(clamping: defaultRestSeconds))
        let endsRest = rest.isActive && progress.untickingEndsRest(setId: id, restStartedBy: restStartedBy?.kotlin)
        let wasBest = bestSetIDs.contains(id)
        guard save({ db in try Sessions.setDone(db, setID: id, isDone: !set.isDone) }) else { return }
        if !set.isDone, !wasBest, bestSetIDs.contains(id) {
            bestsReached += 1
        }
        if let seconds {
            startRest(seconds: seconds.intValue)
            restStartedBy = id
        } else if endsRest {
            skipRest()
        }
    }

    /// Adds a set like the exercise's last one, not done yet. A warm-up is followed by a
    /// standard set. With no set to copy, it's like the day's planned sets or the last time
    /// the exercise was done, or 12 reps of the default weight.
    func addSet(to exerciseID: WorkoutExercise.ID) {
        guard exercises.contains(where: { $0.id == exerciseID }) else { return }
        skipped.remove(exerciseID)
        let sessionID = id
        let dayID = dayID
        let defaultWeightKg = defaultWeightKg
        save { db in
            try Sessions.addSetLikeLast(db, sessionID: sessionID, exerciseID: exerciseID, dayID: dayID,
                                        defaultWeightKg: defaultWeightKg)
        }
    }

    /// Adds an exercise to this workout only, with the sets of the last time it was done, or
    /// three new ones when it never was (`Workouts.addExercise`).
    func addExercise(_ exerciseID: Exercise.ID) {
        let sessionID = id
        let dayID = dayID
        let defaultWeightKg = defaultWeightKg
        save { db in
            try Sessions.addExercise(db, sessionID: sessionID, exerciseID: exerciseID, dayID: dayID,
                                     defaultWeightKg: defaultWeightKg)
        }
    }

    /// Swaps an exercise for another in this workout only (`Workouts.replaceExercise`). The new
    /// one takes the sets left to do, with their types, and its own values from last time.
    func replace(_ exerciseID: Exercise.ID, with replacementID: Exercise.ID) {
        let sessionID = id
        let dayID = dayID
        let defaultWeightKg = defaultWeightKg
        skipped.remove(exerciseID)
        save { db in
            try Sessions.replaceExercise(db, sessionID: sessionID, exerciseID: exerciseID, with: replacementID,
                                         dayID: dayID, defaultWeightKg: defaultWeightKg)
        }
    }

    /// Skips one of the day's exercises for this workout, or brings it back. Its sets stay not
    /// done, so Finish keeps them as skipped and the plan stays the same.
    func setSkipped(_ exerciseID: Exercise.ID, _ isSkipped: Bool) {
        if isSkipped {
            skipped.insert(exerciseID)
        } else {
            skipped.remove(exerciseID)
        }
        save(isActivity: false) { _ in }
    }

    /// Deletes a set, keeping it so Undo can put it back (`AppModel.kt`'s `deleteSet` on
    /// Android).
    func deleteSet(_ id: WorkoutSet.ID) {
        var taken: KitaeCore.WorkoutSet?
        guard save({ db in taken = try Sessions.takeSet(db, setID: id) }) else { return }
        if let taken {
            deletions += 1
            deleted = DeletedSet(id: deletions, set: taken)
        }
    }

    /// Puts back the set deleted last, with its values, done state and place, as Undo does.
    func undoDelete() {
        guard let deleted else { return }
        self.deleted = nil
        save { db in _ = try Sessions.restoreSet(db, set: deleted.set) }
    }

    /// Stops offering Undo for the deletion `id` once its few seconds are up, unless another
    /// set has been deleted since.
    func forgetDeleted(_ id: DeletedSet.ID) {
        if deleted?.id == id { deleted = nil }
    }

    /// Takes an exercise added to this workout out of it, with its sets.
    func removeExercise(_ exerciseID: Exercise.ID) {
        let sessionID = id
        save { db in try Sessions.removeExercise(db, sessionID: sessionID, exerciseID: exerciseID) }
    }

    /// Reads the sets again, after the day's plan was edited.
    func reload() {
        save(isActivity: false) { _ in }
    }

    /// Saves a change, then reads the sets back. Returns false when that failed, after counting
    /// it in `saveProblems` so the screen says "Couldn't save that change" rather than nothing.
    /// `isActivity` is false for what doesn't change the sets, like skipping an exercise.
    @discardableResult
    private func save(isActivity: Bool = true, _ change: (Database) throws -> Void) -> Bool {
        let sessionID = id
        let dayID = dayID
        let skipped = skipped
        var saved = true
        do {
            try database.write(change)
            progress = try database.read { db in
                try Sessions.progress(db, sessionID: sessionID, dayID: dayID, skipped: skipped)
            }
            exercises = progress.exercises.map { WorkoutExercise($0) }
            readBests()
        } catch {
            saved = false
            saveProblems += 1
            Self.log.error("Couldn't save the workout: \(error.localizedDescription, privacy: .public)")
            assertionFailure("Couldn't save the workout: \(error)")
        }
        readLastTimes()
        if saved, isActivity { onActivity?() }
        onChange?()
        return saved
    }

    /// Reads what the exercises were last time, for the ones it hasn't been read for yet: all of
    /// them as the workout opens, then any that join it. Kitae for Android's `AppModel` does the
    /// same.
    private func readLastTimes() {
        let missing = exercises.map(\.id).filter { !lastTimesRead.contains($0) }
        guard !missing.isEmpty else { return }
        let sessionID = id
        do {
            let found = try database.read { db in
                try Exercises.lastTimes(db, exerciseIDs: missing, sessionID: sessionID)
            }
            lastTimes.merge(found) { _, new in new }
            lastTimesRead.formUnion(missing)
        } catch {
            // The line just doesn't show.
            Self.log.error("Couldn't read the last times: \(error.localizedDescription, privacy: .public)")
        }
    }

    /// Works out which done sets hold a new best, when the done sets have changed.
    private func readBests() {
        let done = exercises.flatMap { $0.sets.filter(\.isDone) }
        guard done != bestsFrom else { return }
        bestsFrom = done
        let sessionID = id
        let exercises = progress.exercises
        do {
            bestSetIDs = try database.read { db in try Sessions.bestSetIDs(db, sessionID: sessionID, exercises: exercises) }
        } catch {
            // The marks are only a nicety: without them the workout goes on as before.
            Self.log.error("Couldn't read the new bests: \(error.localizedDescription, privacy: .public)")
            bestSetIDs = []
        }
    }

    // MARK: Rest timer

    func startRest(seconds: Int) {
        restStartedBy = nil
        rest.start(seconds: seconds, at: .now)
        restsStarted += 1
        restChanged()
    }

    func pauseRest() {
        rest.pause(at: .now)
        restChanged()
    }

    func resumeRest() {
        rest.resume(at: .now)
        restChanged()
    }

    /// Adds or takes away time. Taking away more than is left ends the rest.
    func addRest(_ seconds: TimeInterval) {
        rest.add(seconds, at: .now)
        restChanged()
    }

    func skipRest() {
        guard rest.isActive else { return }
        rest.stop()
        restChanged()
    }

    private func restChanged() {
        if !rest.isActive { restStartedBy = nil }
        scheduleRestEnd()
        restStore.save(rest, workoutID: id, workoutStartedAt: startedAt)
        onChange?()
    }

    /// Ends the rest when it runs out, while Kitae is running.
    private func scheduleRestEnd() {
        restEnd?.cancel()
        guard let endsAt = rest.endsAt else { return }
        restEnd = Task { [weak self] in
            let delay = endsAt.timeIntervalSinceNow
            if delay > 0 {
                try? await Task.sleep(for: .seconds(delay))
            }
            guard !Task.isCancelled, let self, self.rest.endsAt == endsAt else { return }
            self.rest.stop()
            self.restsFinished += 1
            self.restChanged()
        }
    }
}
