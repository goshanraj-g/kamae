// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// The order of the muscle chips, and of the sections of exercises. The lats have no chip:
/// they're shown under Back (`MuscleGroup.shown`).
nonisolated let muscleOrder: [MuscleGroup] = [
    .chest, .upperBack, .shoulders, .biceps, .triceps, .forearms,
    .traps, .lowerBack, .core, .quads, .hamstrings, .glutes, .adductors, .abductors, .calves,
]

/// The exercises of one muscle, as a section of a list.
nonisolated struct ExerciseGroup: Identifiable, Sendable {
    /// nil for exercises whose muscle this version of Kitae doesn't know.
    let muscle: MuscleGroup?
    let exercises: [Exercise]

    var title: String { muscle?.name ?? "Other" }
    var id: String { title }
}

/// A muscle's exercises, or every one, in sections by muscle: what lists of exercises show while
/// nothing is searched for.
nonisolated func exerciseGroups(_ exercises: [Exercise], muscle: MuscleGroup?) -> [ExerciseGroup] {
    let found = exercises.filter { muscle == nil || $0.muscle?.shown == muscle?.shown }
    var groups = muscleOrder.compactMap { group -> ExerciseGroup? in
        let items = found.filter { $0.muscle?.shown == group }
        return items.isEmpty ? nil : ExerciseGroup(muscle: group, exercises: items)
    }
    let others = found.filter { $0.muscle == nil }
    if !others.isEmpty {
        groups.append(ExerciseGroup(muscle: nil, exercises: others))
    }
    return groups
}

/// What a list of exercises shows for a search and a muscle chip. Kitae for Android's exercise
/// lists show the same (`Pages.kt`).
nonisolated enum ExerciseListing {
    /// Nothing is searched for: the exercises in sections by muscle.
    case groups([ExerciseGroup])
    /// The exercises that match, best first, in one list.
    case matches([Exercise])
    /// Nothing matches. `suggestions` are exercises with names close to the search, if any are.
    case noMatches(suggestions: [Exercise])

    /// Sections by muscle while nothing is searched for. A search looks through the chosen
    /// muscle's exercises, or every one, with `finder`; `recentIDs`, the exercises done most
    /// recently, newest first, come first among equally good matches.
    init(_ exercises: [Exercise], muscle: MuscleGroup?, search: String, recentIDs: [Int64] = [], finder: ExerciseFinder) {
        let query = search.trimmingCharacters(in: .whitespaces)
        guard !query.isEmpty else {
            self = .groups(exerciseGroups(exercises, muscle: muscle))
            return
        }
        let mine = exercises.filter { muscle == nil || $0.muscle?.shown == muscle?.shown }
        let found = finder.matches(mine, query: query, recentIDs: recentIDs)
        self = found.isEmpty ? .noMatches(suggestions: finder.suggestions(mine, query: query)) : .matches(found)
    }

    /// Nothing matches and nothing is close, so the list is empty but for the offer to make
    /// an exercise.
    var findsNothing: Bool {
        guard case .noMatches(let suggestions) = self else { return false }
        return suggestions.isEmpty
    }
}

/// Chips to show every exercise, or one muscle's.
struct MuscleChips: View {
    @Binding var selection: MuscleGroup?

    var body: some View {
        ScrollView(.horizontal) {
            HStack(spacing: 8) {
                DayChip(title: "All", isSelected: selection == nil) { selection = nil }
                ForEach(muscleOrder) { muscle in
                    DayChip(title: muscle.name, isSelected: selection == muscle) {
                        selection = selection == muscle ? nil : muscle
                    }
                }
            }
        }
        .scrollIndicators(.hidden)
        .contentMargins(.horizontal, 16, for: .scrollContent)
    }
}

/// Shown when a search finds no exercise: offers to make one with that name. Over the empty
/// list when nothing is close to the search, or below the exercises it might have meant.
struct NoExerciseFound: View {
    let search: String
    let onMake: () -> Void

    var body: some View {
        ContentUnavailableView {
            Label("No “\(search)”", systemImage: "magnifyingglass")
        } description: {
            Text("Check the spelling, or make it an exercise of your own.")
        } actions: {
            Button("New exercise", systemImage: "plus", action: onMake)
                .buttonStyle(.borderedProminent)
        }
    }
}
