// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// A finished workout being fixed, over its page: each exercise's sets as the workout shows them
/// (`SetRow`), with + to add a done set, swipe to delete one, the label for its type, and the
/// steps above the keyboard. Every change is saved as it's made. There's no rest timer and no
/// Finish: Done ends editing, and if the workout is the latest of its day and was changed, asks
/// once whether the day's plan takes the corrected sets. Kitae for Android's edit mode in
/// `PastWorkoutScreen.kt`.
struct PastWorkoutEditView: View {
    let editor: PastWorkoutEditor
    /// Called once editing has ended, with how it ended.
    let onEnd: (PastWorkoutEditor.Ending) -> Void

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @FocusState private var focus: SetField?
    @State private var optionsFor: SetOptionsTarget?
    /// The day whose plan Done offers to update.
    @State private var offersPlanFor: String?
    @State private var hasEnded = false

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 16) {
                    ForEach(editor.exercises) { exercise in
                        exerciseSection(exercise)
                    }
                    if editor.exercises.isEmpty {
                        emptyHint
                    }
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 16)
            }
            // Tapping anywhere but a field finishes typing, as in the workout.
            .onTapGesture { focus = nil }
            .scrollDismissesKeyboard(.interactively)
            .scrollIndicators(.hidden)
            .background(Color.paper)
            .safeAreaBar(edge: .bottom) {
                if typing != nil {
                    SetKeyboardBar(editor: editor, typing: typing, formatter: model.weightFormatter) { focus = nil }
                }
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { toolbar }
            .confirmationDialog(
                "Update \(offersPlanFor ?? "the day") too?",
                isPresented: Binding(
                    get: { offersPlanFor != nil },
                    // Either answer, or tapping away, ends editing.
                    set: { if !$0 { end(.done) } }
                ),
                titleVisibility: .visible,
                presenting: offersPlanFor
            ) { day in
                Button("Update \(day)") { editor.updatePlan() }
                Button("Only this workout", role: .cancel) {}
            } message: { day in
                Text("This is your latest \(day), so next time can start from these sets. Only this workout leaves the plan as it is.")
            }
        }
        .sheet(item: $optionsFor) { target in
            SetOptionsSheet(workout: editor, target: target, defaultRestSeconds: model.defaultRestSeconds)
        }
        .interactiveDismissDisabled()
        .task { await openDebugScreen() }
    }

    /// The field being typed in, unless its set is gone.
    private var typing: SetField? { editor.typing(focus) }

    // MARK: Exercises and sets

    private func exerciseSection(_ exercise: WorkoutExercise) -> some View {
        let labels = setLabels(for: exercise.sets.map(\.type))
        return VStack(alignment: .leading, spacing: 6) {
            HStack {
                Text(exercise.exercise.name)
                    .font(.kitaeDisplay(26, relativeTo: .title2))
                    .foregroundStyle(.olive)
                    .multilineTextAlignment(.leading)
                    .accessibilityAddTraits(.isHeader)
                Spacer()
                Button {
                    focus = nil
                    editor.addSet(to: exercise.id)
                } label: {
                    Image(systemName: "plus")
                        .font(.system(size: 15, weight: .bold))
                        .frame(width: 36, height: 36)
                        .background(.oliveSoft, in: .circle)
                        .foregroundStyle(.onOliveSoft)
                        .frame(width: 44, height: 44)
                        .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityLabel("Add a set to \(exercise.exercise.name)")
            }
            .padding(.leading, 8)

            if !exercise.sets.isEmpty {
                SetColumnLabels(isIsometric: exercise.exercise.isIsometric, usesWeight: exercise.exercise.usesWeight,
                                unit: model.weightFormatter.unit)
            }
            ForEach(Array(exercise.sets.enumerated()), id: \.element.id) { index, set in
                SetRow(
                    set: set,
                    label: labels[index],
                    isIsometric: exercise.exercise.isIsometric,
                    usesWeight: exercise.exercise.usesWeight,
                    formatter: model.weightFormatter,
                    focus: $focus,
                    onReps: { reps in editor.update(set.id) { $0.reps = reps } },
                    onWeight: { kg in editor.update(set.id) { $0.weightKg = kg } },
                    onToggleDone: {
                        focus = nil
                        editor.toggleDone(set.id)
                    },
                    onOptions: {
                        focus = nil
                        optionsFor = SetOptionsTarget(id: set.id)
                    }
                )
                .swipeToDelete {
                    focus = nil
                    editor.deleteSet(set.id)
                }
            }
        }
    }

    /// What's left once every set is deleted.
    private var emptyHint: some View {
        VStack(alignment: .leading, spacing: 6) {
            Caption(".no sets")
            Text("Done removes this workout, as it has no sets left.")
                .font(.subheadline)
                .foregroundStyle(.inkSoft)
        }
        .padding(.horizontal, 8)
        .padding(.top, 16)
    }

    // MARK: Toolbar

    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .principal) {
            VStack(spacing: 0) {
                Text(editor.title)
                    .font(.kitaeDisplay(24, relativeTo: .headline))
                    .foregroundStyle(.ink)
                Text(".editing · \(HistoryDates.long(editor.date, today: EpochDay.of(.now)))")
                    .font(.kitaeMono(12, relativeTo: .caption))
                    .foregroundStyle(.inkSoft)
            }
            .accessibilityElement(children: .combine)
        }
        ToolbarItem(placement: .confirmationAction) {
            Button("Done", systemImage: "checkmark") {
                focus = nil
                finish()
            }
        }
    }

    // MARK: Ending

    /// Ends editing, or first asks about the plan when the workout is the latest of its day.
    private func finish() {
        switch editor.finish() {
        case .offersPlan(let day):
            offersPlanFor = day
        case let ending:
            end(ending)
        }
    }

    private func end(_ ending: PastWorkoutEditor.Ending) {
        guard !hasEnded else { return }
        hasEnded = true
        offersPlanFor = nil
        onEnd(ending)
        dismiss()
    }

    // MARK: Debug

    /// `-KitaeScreen workoutfix`: types in the first weight, and `workoutfixplan` asks about the plan.
    private func openDebugScreen() async {
        #if DEBUG
        guard let screen = DebugLaunch.screen, ["workoutfix", "workoutfixplan"].contains(screen),
              DebugLaunch.consume("\(screen)-edit") else { return }
        try? await Task.sleep(for: .milliseconds(700))
        guard let set = editor.exercises.first(where: \.exercise.usesWeight)?.sets.first else { return }
        editor.update(set.id) { $0.weightKg += 2.5 }
        if screen == "workoutfixplan" {
            finish()
        } else {
            focus = .weight(set.id)
        }
        #endif
    }
}
