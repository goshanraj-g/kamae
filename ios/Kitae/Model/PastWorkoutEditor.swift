// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import Observation
import os

/// A finished workout being fixed from its page: its sets' reps, weight and type, which are
/// done, and sets added or deleted. Every change is saved straight away and the sets are read
/// back, as the workout in progress does (`Workout`), but nothing starts a rest. Records, stats
/// and You read the database, so they follow once `onChange` has told the app. Kitae for
/// Android's `PastWorkoutScreen` makes the same changes through its `AppModel`.
@Observable
final class PastWorkoutEditor: Identifiable, SetEditing {
    let id: Int64
    /// The workout's day. nil for an empty workout, or if the day was deleted.
    let dayID: Int64?
    /// The day's name, or the weekday for a workout without one.
    let title: String
    private(set) var exercises: [WorkoutExercise]
    /// Whether anything was changed, so leaving can offer to update the day.
    private(set) var hasChanges = false
    /// The sets added while editing, which can join the day's plan.
    private(set) var addedSetIDs: [Int64] = []
    let defaultWeightKg: Double
    /// Called after every change, so History, records and You read the database again.
    @ObservationIgnored var onChange: (() -> Void)?

    private let database: KitaeDatabase

    private static let log = Logger(subsystem: "ca.gureet.kitae", category: "history")

    /// The finished workout with this id, or nil if there isn't one. One still going is changed
    /// from its own screen instead.
    init?(id: Int64, database: KitaeDatabase, defaultWeightKg: Double) throws {
        guard let summary = try database.read({ db in try Sessions.summary(db, id: id) }), summary.isFinished else { return nil }
        self.id = id
        dayID = summary.dayID
        title = summary.title
        exercises = try database.read { db in try Sessions.exercises(db, sessionID: id, dayID: nil) }
        self.database = database
        self.defaultWeightKg = defaultWeightKg
    }

    /// Changes a set's reps, weight, type or rest.
    func update(_ id: WorkoutSet.ID, _ change: (inout WorkoutSet) -> Void) {
        guard let old = set(id) else { return }
        var new = old
        change(&new)
        guard new != old else { return }
        save { db in try Sessions.update(db, set: new) }
    }

    /// Ticks a set off, or unticks it. No rest starts: this workout is over.
    func toggleDone(_ id: WorkoutSet.ID) {
        guard let set = set(id) else { return }
        save { db in try Sessions.setDone(db, setID: id, isDone: !set.isDone) }
    }

    /// Adds a done set like the exercise's last one, as + does in the workout. A warm-up is
    /// followed by a standard set.
    func addSet(to exerciseID: WorkoutExercise.ID) {
        guard exercises.contains(where: { $0.id == exerciseID }) else { return }
        let sessionID = id
        let dayID = dayID
        let defaultWeightKg = defaultWeightKg
        var added: Int64?
        save { db in
            added = try Sessions.addDoneSetLikeLast(db, sessionID: sessionID, exerciseID: exerciseID, dayID: dayID,
                                                    defaultWeightKg: defaultWeightKg)
        }
        if let added { addedSetIDs.append(added) }
    }

    func deleteSet(_ id: WorkoutSet.ID) {
        save { db in try Sessions.deleteSet(db, setID: id) }
        addedSetIDs.removeAll { $0 == id }
    }

    /// What leaving edit mode leads to.
    enum Ending: Equatable {
        /// Nothing more to ask.
        case done
        /// Every set was deleted, so the workout was too, as Finish removes an empty one.
        case deleted
        /// The workout is the latest of its day and was changed: its sets can go into the day.
        case offersPlan(dayName: String)
    }

    /// Ends editing. A workout left with no sets is removed. One that was changed and is the
    /// latest of its day offers to update the day, once; an older one never does, as its sets
    /// would undo what came after it.
    func finish() -> Ending {
        let sessionID = id
        do {
            let (isThere, isLatest) = try database.write { db -> (Bool, Bool) in
                guard try Sessions.endEditing(db, sessionID: sessionID) else { return (false, false) }
                let isLatest = try Sessions.isLatestOfDay(db, sessionID: sessionID)
                return (true, isLatest)
            }
            if !isThere {
                onChange?()
                return .deleted
            }
            return hasChanges && isLatest && dayID != nil ? .offersPlan(dayName: title) : .done
        } catch {
            Self.log.error("Couldn't finish editing the workout: \(error.localizedDescription, privacy: .public)")
            return .done
        }
    }

    /// Takes the corrected sets into the day's plan, as Finish does, with the sets added while
    /// editing joining it. The shared module checks again that this is the latest workout of its
    /// day, and changes nothing if it isn't.
    func updatePlan() {
        let sessionID = id
        let added = addedSetIDs
        do {
            try database.write { db in try Sessions.applyEdits(db, sessionID: sessionID, addedSetIDs: added) }
        } catch {
            Self.log.error("Couldn't update the plan: \(error.localizedDescription, privacy: .public)")
            assertionFailure("Couldn't update the plan: \(error)")
        }
        onChange?()
    }

    /// Saves a change, then reads the sets back.
    private func save(_ change: (Database) throws -> Void) {
        let sessionID = id
        do {
            try database.write(change)
            exercises = try database.read { db in try Sessions.exercises(db, sessionID: sessionID, dayID: nil) }
            hasChanges = true
        } catch {
            Self.log.error("Couldn't save the workout: \(error.localizedDescription, privacy: .public)")
            assertionFailure("Couldn't save the workout: \(error)")
        }
        onChange?()
    }
}
