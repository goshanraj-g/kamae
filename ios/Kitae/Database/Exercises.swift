// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Foundation
import KitaeCore

/// The sets of one exercise done in one workout. Kitae for Android's `ExerciseSession`.
nonisolated struct ExerciseSession: Identifiable, Hashable, Sendable {
    /// The workout's id.
    var id: Int64
    var date: Int
    /// The plan day's name, while the day still exists.
    var dayName: String?
    var sets: [SetDraft]

    /// Warm-ups only count when nothing else was done, as on Android.
    var workSets: [SetDraft] {
        core.workSets.map { SetDraft($0) }
    }

    var heaviest: SetDraft? { core.heaviest.map { SetDraft($0) } }

    /// On an assisted machine: the set with the least help.
    var leastHelp: SetDraft? { core.leastHelp.map { SetDraft($0) } }

    var mostReps: Int { Int(core.mostReps) }

    /// The set to show for it: the heaviest, the one with the least help on an assisted
    /// machine, or the one with the most reps when the exercise doesn't use weight.
    func best(usesWeight: Bool, assisted: Bool = false) -> SetDraft? {
        core.best(usesWeight: usesWeight, assisted: assisted).map { SetDraft($0) }
    }
}

/// The heaviest set, and of the heaviest, the one with the most reps.
nonisolated func heaviestSet(_ sets: [SetDraft]) -> SetDraft? {
    ExercisesKt.heaviestSet(sets: sets.map(\.core)).map { SetDraft($0) }
}

/// The weight a set suggests could be lifted once, by Epley's formula with reps counted up to
/// 12. nil for a warm-up, or a set without reps or weight. The shared module works it out.
nonisolated func estimatedMax(_ set: SetDraft) -> Double? {
    ExercisesKt.estimatedMax(set: set.core)?.doubleValue
}

/// On an assisted machine, whose weight is the help it gives: the set with the least help,
/// and of those, the one with the most reps.
nonisolated func leastHelpSet(_ sets: [SetDraft]) -> SetDraft? {
    ExercisesKt.leastHelpSet(sets: sets.map(\.core)).map { SetDraft($0) }
}

/// How an exercise went over a stretch of time, for the chart on its page: the heaviest set
/// each time, or its estimated one-rep max, the least help on an assisted machine, or the most
/// reps or longest hold when it's done without weight. With more workouts in the range than
/// `maxPoints`, each point is the best of a week or a few. Kitae for Android's progress chart.
nonisolated struct ExerciseProgress: Hashable, Sendable {
    enum Measure: Hashable, Sendable {
        /// Kilograms lifted: the heaviest set's, or the estimated one-rep max (see `metric`).
        case weight
        /// An assisted machine's help, which goes down as people get stronger.
        case help
        case reps
        case seconds

        /// Kilograms, of weight or of help.
        var isWeight: Bool { self == .weight || self == .help }
    }

    /// What the chart can follow for a lift: its best set, or its estimated one-rep max
    /// (Epley's, up to 12 reps, from working sets).
    enum Metric: Hashable, Sendable {
        case best, estimatedMax

        var core: KitaeCore.ExerciseProgress.Metric {
            self == .estimatedMax ? KitaeCore.ExerciseProgress.Metric.estimatedMax : KitaeCore.ExerciseProgress.Metric.best
        }

        init(_ metric: KitaeCore.ExerciseProgress.Metric) {
            self = metric.name == "EstimatedMax" ? .estimatedMax : .best
        }
    }

    /// How far back the chart goes, counted back from today.
    enum Range: Hashable, Sendable, CaseIterable {
        case oneMonth, threeMonths, sixMonths, oneYear, all

        var core: KitaeCore.ExerciseProgress.Range {
            switch self {
            case .oneMonth: KitaeCore.ExerciseProgress.Range.oneMonth
            case .threeMonths: KitaeCore.ExerciseProgress.Range.threeMonths
            case .sixMonths: KitaeCore.ExerciseProgress.Range.sixMonths
            case .oneYear: KitaeCore.ExerciseProgress.Range.oneYear
            case .all: KitaeCore.ExerciseProgress.Range.all
            }
        }

        init(_ range: KitaeCore.ExerciseProgress.Range) {
            self = switch range.name {
            case "OneMonth": .oneMonth
            case "ThreeMonths": .threeMonths
            case "SixMonths": .sixMonths
            case "OneYear": .oneYear
            default: .all
            }
        }
    }

    struct Point: Identifiable, Hashable, Sendable {
        /// The workout's id.
        var id: Int64
        var date: Int
        /// Kilograms, reps or seconds.
        var value: Double
    }

    /// The most points the chart draws, like Android's.
    static let maxPoints = Int(KitaeCore.ExerciseProgress.Companion.shared.MAX_POINTS)

    /// What the chart's switch offers: an estimated one-rep max only for a lift with weight,
    /// not for a hold, and not on an assisted machine.
    var metrics: [Metric]
    /// What the chart follows: `.best` when the one asked for isn't offered.
    var metric: Metric
    var measure: Measure
    /// Oldest first.
    var points: [Point]

    /// `history` is newest first, as `Exercises.history` reads it. `range` counts back from
    /// `today`, the newest workout's day without it.
    init(history: [ExerciseSession], isIsometric: Bool, usesWeight: Bool = true, assisted: Bool = false,
         metric: Metric = .best, range: Range = .all, today: Int? = nil) {
        self.init(core: history.map(\.core), isIsometric: isIsometric, usesWeight: usesWeight, assisted: assisted,
                  metric: metric, range: range, today: today ?? history.first?.date ?? 0)
    }

    /// The same from the shared module's sessions, which a page keeps to switch without
    /// converting them again.
    init(core history: [KitaeCore.ExerciseSession], isIsometric: Bool, usesWeight: Bool, assisted: Bool,
         metric: Metric, range: Range, today: Int) {
        let progress = KitaeCore.ExerciseProgress(history: history, isIsometric: isIsometric, usesWeight: usesWeight,
                                                  assisted: assisted, metric: metric.core, range: range.core,
                                                  today: Int64(today))
        metrics = progress.metrics.map { Metric($0) }
        self.metric = Metric(progress.metric)
        measure = switch progress.measure.name {
        case "Help": .help
        case "Reps": .reps
        case "Seconds": .seconds
        default: .weight
        }
        points = progress.points.map { Point(id: $0.id, date: Int($0.date), value: $0.value) }
        change = progress.change
    }

    /// The last value less the first; less help shows as a drop.
    let change: Double

    /// The range the chart opens on: three months, or the shortest longer one with two
    /// workouts to draw a line between.
    static func openingRange(history: [ExerciseSession], today: Int) -> Range {
        openingRange(core: history.map(\.core), today: today)
    }

    static func openingRange(core history: [KitaeCore.ExerciseSession], today: Int) -> Range {
        Range(KitaeCore.ExerciseProgress.Companion.shared.openingRange(history: history, today: Int64(today)))
    }
}

/// An exercise's best sets ever.
nonisolated struct ExerciseRecords: Hashable, Sendable {
    /// The heaviest set, or on an assisted machine the one with the least help, with the most
    /// reps among those.
    var best: SetDraft?
    /// The set with the most reps, or the longest hold, and the heaviest of those (on an
    /// assisted machine, the one with the least help).
    var mostReps: SetDraft?
    var workoutCount: Int
    /// The day of the workout with the best set, the latest if it was done more than once.
    var bestDate: Int?
    /// The best working set at each rep count from 1 to 12 that's been done, fewest reps
    /// first: the heaviest, or the one with the least help on an assisted machine.
    var byReps: [SetDraft]

    init(history: [ExerciseSession], assisted: Bool = false) {
        let records = KitaeCore.ExerciseRecords(history: history.map(\.core), assisted: assisted)
        best = records.best.map { SetDraft($0) }
        mostReps = records.mostReps.map { SetDraft($0) }
        workoutCount = Int(records.workoutCount)
        bestDate = records.bestDate.map { Int($0.int64Value) }
        byReps = records.byReps.map { SetDraft($0) }
    }
}

/// A record a workout's sets beat: an exercise's heaviest set (on an assisted machine, the one
/// with the least help), its estimated one-rep max, or its most reps or longest hold, better
/// than in every workout before.
nonisolated struct NewBest: Identifiable, Hashable, Sendable {
    enum Record: Hashable, Sendable {
        case heaviest, leastHelp, estimatedMax, mostReps, longestHold

        /// As the exercise's page names it.
        var name: String {
            switch self {
            case .heaviest: "Heaviest set"
            case .leastHelp: "Least help"
            case .estimatedMax: "Estimated 1RM"
            case .mostReps: "Most reps"
            case .longestHold: "Longest hold"
            }
        }
    }

    var exercise: Exercise
    var record: Record
    /// The set that beat it.
    var set: SetDraft
    /// The best before it.
    var previous: SetDraft

    var id: String { "\(exercise.id) \(record)" }

    /// The records `workout`, one of `history`'s workouts (newest first, as `Exercises.history`
    /// reads it), beat. They're the ones on the exercise's page: the heaviest set, the most
    /// weight first and then the most reps; and the most reps, which have to go up, so a heavier
    /// set with the same reps counts once. Without weight, only the reps or seconds count. None
    /// the first time an exercise is done, as there's nothing to beat, and none from warm-ups.
    /// A lift with weight, not held or assisted, also has its estimated one-rep max, left out
    /// when the set that beat it is the one that beat the heaviest.
    static func find(exercise: Exercise, history: [ExerciseSession], workout id: Int64) -> [NewBest] {
        KitaeCore.NewBest.Companion.shared.find(exercise: exercise.core, history: history.map(\.core), workoutId: id)
            .map { NewBest($0) }
    }
}

/// The exercises Kitae knows, its own and people's, read and written the way Kitae for
/// Android does (its `ExerciseDao`).
nonisolated enum Exercises {
    static func all(_ db: Database) throws -> [Exercise] {
        try db.core.exercises().map { Exercise($0) }
    }

    static func exercise(_ db: Database, id: Int64) throws -> Exercise? {
        try db.core.exercise(id: id).map { Exercise($0) }
    }

    /// Adds an exercise. Throws a `NameProblem` if the name can't be used.
    @discardableResult
    static func create(_ db: Database, _ draft: ExerciseDraft) throws -> Int64 {
        try naming {
            try db.core.createExercise(
                name: draft.name, muscle: draft.muscle.rawValue, isIsometric: draft.isIsometric, usesWeight: draft.usesWeight,
                restSeconds: draft.restSeconds.map { KotlinInt(int: Int32(clamping: $0)) }, instructions: draft.instructions,
                reference: draft.reference
            )
        }
    }

    /// Saves an exercise's details. Throws a `NameProblem` if the name can't be used.
    static func update(_ db: Database, id: Int64, _ draft: ExerciseDraft) throws {
        try naming {
            try db.core.updateExercise(
                id: id, name: draft.name, muscle: draft.muscle.rawValue, isIsometric: draft.isIsometric, usesWeight: draft.usesWeight,
                restSeconds: draft.restSeconds.map { KotlinInt(int: Int32(clamping: $0)) }, instructions: draft.instructions,
                reference: draft.reference
            )
        }
    }

    /// Deletes an exercise. Like on Android, it goes from every plan, and its sets go from
    /// past workouts. Its note goes too.
    static func delete(_ db: Database, id: Int64) throws {
        try db.core.deleteExercise(id: id)
    }

    /// The sets of an exercise done in each workout, newest first. Kitae for Android's
    /// `exerciseHistory`.
    static func history(_ db: Database, exerciseID: Int64) throws -> [ExerciseSession] {
        try db.core.exerciseHistory(exerciseId: exerciseID).map { ExerciseSession($0) }
    }

    /// For each exercise, the sets done in the newest workout that had any.
    static func lastSessions(_ db: Database) throws -> [Int64: ExerciseSession] {
        byInt64(try db.core.lastSessions()).mapValues { ExerciseSession($0) }
    }

    /// What each exercise was the last time it was done, for the line under it during the
    /// workout `sessionID`: the sets done in the newest finished workout but that one, of any
    /// day, without warm-ups. Exercises never done before aren't in it. Kitae for Android reads
    /// it the same way (`Exercises.lastTimes`).
    static func lastTimes(_ db: Database, exerciseIDs: [Int64], sessionID: Int64) throws -> [Int64: ExerciseSession] {
        byInt64(try db.core.lastTimes(exerciseIds: exerciseIDs.map(\.kotlin), workoutId: sessionID)).mapValues { ExerciseSession($0) }
    }

    /// The records a finished workout's exercises beat, in the order they were done. See
    /// `NewBest`.
    static func newBests(_ db: Database, workoutID: Int64) throws -> [NewBest] {
        try db.core.workoutBests(workoutId: workoutID).map { NewBest($0) }
    }

    /// The exercises done most recently, at most `limit` of them: the newest workout's in the
    /// order they were done, then the ones before it.
    static func recentIDs(_ db: Database, limit: Int) throws -> [Int64] {
        int64s(try db.core.recentExerciseIds(limit: Int32(clamping: limit)))
    }

    /// A reference as it's saved: trimmed, with https:// in front when it has no scheme, or
    /// nil when it's empty. The shared module saves it so.
    static func savedReference(_ text: String) -> String? {
        KitaeCore.Exercises.Companion.shared.savedReference(text: text)
    }
}

/// Finds exercises by what's typed: words in any order, the start of a word, short forms like
/// "db" or "rdl", other names Kitae's exercises go by, and small typos. It's the shared
/// module's `ExerciseSearch` (`ExerciseSearch.kt`), which Kitae for Android's search uses too,
/// so both apps find the same exercises in the same order.
nonisolated struct ExerciseFinder {
    let core: KitaeCore.ExerciseSearch

    /// Without other names for exercises, for previews and tests.
    static var plain: ExerciseFinder {
        ExerciseFinder(core: KitaeCore.ExerciseSearch.Companion.shared.none)
    }

    /// How many exercises done lately a search is given to put first among equally good matches.
    static let recentCount = 20

    /// The exercises of `exercises` that match `query`, best first, and none for a blank query.
    /// Of matches as good as each other, the ones in `recentIDs` (done most recently, newest
    /// first) come first.
    func matches(_ exercises: [Exercise], query: String, recentIDs: [Int64] = []) -> [Exercise] {
        let ids = core.rank(entries: exercises.map(\.searchEntry), query: query, recentIds: recentIDs.map(\.kotlin))
        return Self.exercises(int64s(ids), of: exercises)
    }

    /// When nothing matches `query`: up to `limit` exercises with names close to it, closest
    /// first, to ask whether it's one of them. None when something matches, or nothing is close.
    func suggestions(_ exercises: [Exercise], query: String, limit: Int = 3) -> [Exercise] {
        let ids = core.suggestions(entries: exercises.map(\.searchEntry), query: query, limit: Int32(clamping: limit))
        return Self.exercises(int64s(ids), of: exercises)
    }

    /// The exercises with `ids`, in that order.
    private static func exercises(_ ids: [Int64], of exercises: [Exercise]) -> [Exercise] {
        let byID = Dictionary(exercises.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return ids.compactMap { byID[$0] }
    }
}

nonisolated extension Exercise {
    /// The exercise as search sees it. People's own exercises have no library key, so they're
    /// found by their name alone.
    var searchEntry: KitaeCore.SearchEntry {
        KitaeCore.SearchEntry(id: id, name: name, libraryKey: libraryKey)
    }
}

nonisolated extension KitaeDatabase {
    /// The search for this database's exercises, with the other names Kitae's own exercises go
    /// by in its starter exercises.
    var exerciseFinder: ExerciseFinder {
        ExerciseFinder(core: core.exerciseSearch)
    }
}
