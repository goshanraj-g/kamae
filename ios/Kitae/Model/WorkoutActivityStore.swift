// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import KitaeCore

/// The last time anything changed in the workout in progress: a set ticked, unticked, changed,
/// added or deleted, or the workout started (`WorkoutActivity` in `IdleWorkout.kt`).
nonisolated struct LastActivity: Codable, Equatable, Sendable {
    var workoutID: Int64
    /// Milliseconds since 1970.
    var at: Int64
}

/// When a workout left open is finished for people, as the shared module decides it
/// (`IdleWorkout.kt`): after two hours without a change, at the time of that change.
nonisolated enum IdleWorkouts {
    /// What to keep from now on, and when the workout `workoutID`, started at `startedAt`, ended
    /// if it's to be finished now. With no workout going, nothing is kept; a workout with no time
    /// kept, or another workout's, gets its two hours from `now`.
    static func check(now: Int64, kept: LastActivity?, workoutID: Int64?,
                      startedAt: Int64?) -> (keep: LastActivity?, finishAt: Int64?) {
        let check = KitaeCore.IdleWorkout.shared.check(
            now: now,
            kept: kept.map { KitaeCore.WorkoutActivity(workoutId: $0.workoutID, at: $0.at) },
            workoutId: workoutID?.kotlin,
            startedAt: startedAt?.kotlin
        )
        return (check.keep.map { LastActivity(workoutID: $0.workoutId, at: $0.at) }, check.finishAt?.int64Value)
    }
}

/// Keeps the time of the last change to the workout in progress, beside the rest timer, since
/// sets have no times of their own.
final class WorkoutActivityStore {
    private let defaults: UserDefaults?
    private let key = "workoutActivity"
    /// What's kept without UserDefaults.
    private var inMemory: LastActivity?

    init(defaults: UserDefaults?) {
        self.defaults = defaults
    }

    static var standard: WorkoutActivityStore { WorkoutActivityStore(defaults: .standard) }

    /// Keeps it in memory only, for tests and example data.
    static var none: WorkoutActivityStore { WorkoutActivityStore(defaults: nil) }

    func load() -> LastActivity? {
        guard let defaults else { return inMemory }
        guard let data = defaults.data(forKey: key) else { return nil }
        return try? JSONDecoder().decode(LastActivity.self, from: data)
    }

    /// Keeps `activity`, or nothing when it's nil.
    func save(_ activity: LastActivity?) {
        guard let defaults else {
            inMemory = activity
            return
        }
        if let activity, let data = try? JSONEncoder().encode(activity) {
            defaults.set(data, forKey: key)
        } else {
            defaults.removeObject(forKey: key)
        }
    }

    /// Something changed in workout `workoutID` at `date`.
    func record(workoutID: Int64, at date: Date) {
        save(LastActivity(workoutID: workoutID, at: date.epochMilliseconds))
    }
}
