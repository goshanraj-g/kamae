// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import KitaeCore

/// What the You tab counts for this week: the finished workouts with a set done, and their
/// minutes. The shared module counts them (`Week.kt`).
nonisolated struct WorkoutTotals: Equatable, Sendable {
    var workouts = 0
    var minutes = 0
}

nonisolated extension WorkoutTotals {
    init(_ workouts: [WorkoutSummary]) {
        let totals = WeekKt.workoutTotals(workouts: workouts.map(\.core))
        self.init(workouts: Int(totals.workouts), minutes: Int(totals.minutes))
    }
}

/// The first day of the week `today` is in, on the phone's first day of the week.
nonisolated func startOfWeek(_ today: Int, firstWeekday: Int) -> Int {
    Int(WeekKt.startOfWeek(today: Int64(today), firstWeekday: Int32(firstWeekday)))
}
