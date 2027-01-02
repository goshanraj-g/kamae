// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// Picks an exercise to add to a day: one done lately, or search for it, best matches first,
/// narrow it down by muscle, or make a new one. A workout's Replace opens it too, on the muscle of
/// the exercise being replaced.
struct ExercisePicker: View {
    let dayName: String
    /// The exercises the day has already. They're ticked and can't be added twice.
    let added: Set<Exercise.ID>
    /// The title, when it isn't "Add to" the day.
    let title: String?
    let onPick: (Exercise) -> Void

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var exercises: [Exercise] = []
    /// The exercises done most recently, newest first.
    @State private var recentIDs: [Exercise.ID] = []
    @State private var hasLoaded = false
    @State private var search = ""
    @State private var muscle: MuscleGroup?
    @State private var showsEditor = false
    /// An exercise that was just made, to add once the editor is gone.
    @State private var madeExercise: Exercise.ID?

    /// `muscle` is the chip picked to begin with, nil for every muscle.
    init(dayName: String, added: Set<Exercise.ID>, title: String? = nil, muscle: MuscleGroup? = nil,
         onPick: @escaping (Exercise) -> Void) {
        self.dayName = dayName
        self.added = added
        self.title = title
        self.onPick = onPick
        _muscle = State(initialValue: muscle?.shown)
    }

    var body: some View {
        let listing = self.listing
        NavigationStack {
            List {
                if !recent.isEmpty {
                    Section {
                        ForEach(recent) { exercise in
                            row(exercise)
                        }
                    } header: {
                        SectionCaption(".recent")
                    }
                }
                switch listing {
                case .groups(let groups):
                    ForEach(groups) { group in
                        Section {
                            ForEach(group.exercises) { exercise in
                                row(exercise)
                            }
                        } header: {
                            SectionCaption(".\(group.title.lowercased())")
                        }
                    }
                case .matches(let found):
                    Section {
                        ForEach(found) { exercise in
                            row(exercise)
                        }
                    } header: {
                        SectionCaption(".matches")
                    }
                case .noMatches(let suggestions):
                    if !suggestions.isEmpty {
                        Section {
                            ForEach(suggestions) { exercise in
                                row(exercise)
                            }
                        } header: {
                            SectionCaption(".did you mean")
                        }
                        Section {
                            NoExerciseFound(search: search) { showsEditor = true }
                                .listRowBackground(Color.clear)
                        }
                    }
                }
            }
            .listSectionSpacing(12)
            .environment(\.defaultMinListRowHeight, 52)
            .scrollContentBackground(.hidden)
            .background(Color.paper)
            .overlay {
                if hasLoaded, listing.findsNothing {
                    NoExerciseFound(search: search) { showsEditor = true }
                }
            }
            .safeAreaBar(edge: .top) {
                MuscleChips(selection: $muscle)
                    .padding(.vertical, 6)
            }
            .searchable(text: $search, placement: .navigationBarDrawer(displayMode: .always), prompt: "Search \(exercises.count) exercises")
            .navigationTitle(title ?? "Add to \(dayName)")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Cancel", systemImage: "xmark") { dismiss() }
                }
                ToolbarItem(placement: .primaryAction) {
                    Button("New exercise", systemImage: "plus") { showsEditor = true }
                }
            }
        }
        .sheet(isPresented: $showsEditor, onDismiss: addMadeExercise) {
            ExerciseEditor(draft: ExerciseDraft(name: search.trimmingCharacters(in: .whitespaces), muscle: muscle ?? .chest)) { id in
                madeExercise = id
            }
            .environment(model)
        }
        .task {
            do {
                let loaded = try model.database.read { db in
                    // Enough to fill the section after leaving out the day's own, and for search to
                    // put the ones done lately first.
                    let limit = max(Self.recentCount + added.count, ExerciseFinder.recentCount)
                    return (try Exercises.all(db), try Exercises.recentIDs(db, limit: limit))
                }
                exercises = loaded.0
                recentIDs = loaded.1
            } catch {
                model.problem = "Couldn't read the exercises. \(error.localizedDescription)"
            }
            hasLoaded = true
        }
    }

    private var listing: ExerciseListing {
        ExerciseListing(exercises, muscle: muscle, search: search, recentIDs: recentIDs, finder: model.database.exerciseFinder)
    }

    /// How many exercises done lately the picker offers first.
    private static let recentCount = 5

    /// The exercises done most recently that the day doesn't have yet, while nothing is
    /// searched for and every muscle shows.
    private var recent: [Exercise] {
        guard muscle == nil, search.trimmingCharacters(in: .whitespaces).isEmpty else { return [] }
        let byID = Dictionary(exercises.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
        return Array(recentIDs.filter { !added.contains($0) }.compactMap { byID[$0] }.prefix(Self.recentCount))
    }

    private func row(_ exercise: Exercise) -> some View {
        let isAdded = added.contains(exercise.id)
        return Button {
            onPick(exercise)
            dismiss()
        } label: {
            HStack(spacing: 10) {
                Text(exercise.name)
                    .foregroundStyle(isAdded ? Color.inkSoft : Color.ink)
                Spacer(minLength: 8)
                Image(systemName: isAdded ? "checkmark" : "plus")
                    .fontWeight(.semibold)
                    .foregroundStyle(isAdded ? Color.olive : Color.inkFaint)
            }
            .contentShape(.rect)
        }
        .disabled(isAdded)
        .listRowBackground(Color.card)
        .accessibilityLabel(exercise.name)
        .accessibilityValue(isAdded ? "Already in \(dayName)" : "")
    }

    /// Adds a new exercise to the day straight away, as it was made to be added.
    private func addMadeExercise() {
        guard let madeExercise else { return }
        self.madeExercise = nil
        let exercise = try? model.database.read { db in try Exercises.exercise(db, id: madeExercise) }
        guard let exercise else { return }
        onPick(exercise)
        dismiss()
    }
}
