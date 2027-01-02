// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// The workout in progress: every exercise's sets, the rest timer and Finish.
struct WorkoutView: View {
    @Environment(AppModel.self) private var model
    let workout: Workout

    @FocusState private var focus: SetField?
    @State private var optionsFor: SetOptionsTarget?
    /// The exercise whose note is being changed.
    @State private var noteFor: Exercise?
    @State private var finishQuestion: FinishQuestion?
    @State private var confirmsDiscard = false
    /// The workout's plan, being edited over the workout.
    @State private var editing: PlanEditor?
    @State private var addsExercise = false
    /// The exercise its ⋯ is asking to take out of the workout.
    @State private var removing: WorkoutExercise?
    /// The exercise its ⋯ is swapping for another, for this workout only.
    @State private var replacing: WorkoutExercise?
    /// Whether "Couldn't save that change" is showing.
    @State private var showsSaveProblem = false
    /// The set whose weight was changed last, which the keyboard bar offers to give to the
    /// remaining sets.
    @State private var changedWeight: WorkoutSet.ID?
    /// The exercises whose cards are folded to their name, kept while Kamae runs.
    @State private var collapsed: Set<WorkoutExercise.ID> = []

    var body: some View {
        NavigationStack {
            ScrollView {
                LazyVStack(alignment: .leading, spacing: 16) {
                    ForEach(workout.exercises) { exercise in
                        exerciseSection(exercise)
                    }
                    if workout.exercises.isEmpty {
                        emptyHint
                    }
                    addExerciseButton
                }
                .padding(.horizontal, 16)
                .padding(.top, 8)
                .padding(.bottom, 16)
            }
            // Tapping anywhere but a field finishes typing. Fields and buttons take their own taps.
            .onTapGesture { focus = nil }
            .scrollDismissesKeyboard(.interactively)
            .scrollIndicators(.hidden)
            .background(Color.paper)
            .safeAreaBar(edge: .bottom) {
                // The bottom of the safe area sits on top of the keyboard while one is up. Notices
                // go above the bars, so they never cover the rest timer or Finish.
                VStack(spacing: 8) {
                    notices
                    if typing == nil {
                        bottomBar
                    } else {
                        keyboardBar
                    }
                }
                .animation(.snappy, value: workout.deleted?.id)
                .animation(.snappy, value: showsSaveProblem)
            }
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { mainToolbar }
            .confirmationDialog("Discard workout?", isPresented: $confirmsDiscard, titleVisibility: .visible) {
                Button("Discard workout", role: .destructive) { model.discardWorkout() }
            } message: {
                Text("This workout and its sets will be removed. Your plan stays the same.")
            }
            .confirmationDialog(
                "Remove \(removing?.exercise.name ?? "exercise")?",
                isPresented: Binding(get: { removing != nil }, set: { if !$0 { removing = nil } }),
                titleVisibility: .visible,
                presenting: removing
            ) { exercise in
                Button("Remove from workout", role: .destructive) { workout.removeExercise(exercise.id) }
            } message: { exercise in
                Text(exercise.sets.count == 1
                     ? "Its set will be removed from this workout."
                     : "Its \(exercise.sets.count) sets will be removed from this workout.")
            }
            .navigationDestination(item: $editing) { editor in
                PlanEditView(editor: editor)
            }
            .appRoutes()
        }
        .sheet(item: $optionsFor) { target in
            SetOptionsSheet(workout: workout, target: target, defaultRestSeconds: model.defaultRestSeconds)
        }
        .sheet(item: $noteFor) { exercise in
            ExerciseNoteSheet(exercise: exercise, note: model.exerciseNotes[exercise.id])
                .environment(model)
        }
        .sheet(isPresented: $addsExercise) {
            ExercisePicker(dayName: "this workout", added: Set(workout.exercises.map(\.id))) { exercise in
                workout.addExercise(exercise.id)
            }
            .environment(model)
        }
        // Replace starts on the old exercise's muscle.
        .sheet(item: $replacing) { old in
            ExercisePicker(
                dayName: "this workout",
                added: Set(workout.exercises.map(\.id)),
                title: "Replace \(old.exercise.name)",
                muscle: old.exercise.muscle
            ) { exercise in
                workout.replace(old.id, with: exercise.id)
            }
            .environment(model)
        }
        .sensoryFeedback(.success, trigger: workout.doneCount) { old, new in new > old }
        // A light tap on top when the set ticked is a new best, marked on its row.
        .sensoryFeedback(.impact(weight: .light), trigger: workout.bestsReached)
        .sensoryFeedback(.warning, trigger: workout.restsFinished)
        .sensoryFeedback(.error, trigger: workout.saveProblems)
        .onChange(of: workout.saveProblems) { showsSaveProblem = true }
        .task { await openDebugScreen() }
    }

    /// The field being typed in, unless its set is gone.
    private var typing: SetField? { workout.typing(focus) }

    // MARK: Exercises and sets

    /// An exercise's card: its header, the labels over its sets, a row for each set, and Add set
    /// under them. Collapsed, it shows only its name and how many of its sets are done.
    private func exerciseSection(_ exercise: WorkoutExercise) -> some View {
        let isSkipped = workout.skipped.contains(exercise.id)
        let isCollapsed = collapsed.contains(exercise.id)
        return VStack(alignment: .leading, spacing: 6) {
            exerciseHeader(exercise, isSkipped: isSkipped, isCollapsed: isCollapsed)
            if !isCollapsed {
                setRows(exercise, isSkipped: isSkipped)
                addSetButton(exercise)
            }
        }
        .padding(10)
        .background(.card, in: .rect(cornerRadius: 24))
    }

    /// The name, which opens the exercise's page, with its muscles and note under it, or, while
    /// collapsed, how many of its sets are done; then the chevron that collapses it and its ⋯.
    private func exerciseHeader(_ exercise: WorkoutExercise, isSkipped: Bool, isCollapsed: Bool) -> some View {
        HStack(alignment: .top, spacing: 0) {
            VStack(alignment: .leading, spacing: 3) {
                NavigationLink(value: AppRoute.exercise(exercise.id)) {
                    HStack(alignment: .firstTextBaseline, spacing: 6) {
                        Text(exercise.exercise.name)
                            .font(.kitaeDisplay(26, relativeTo: .title2))
                            .foregroundStyle(.olive)
                            .multilineTextAlignment(.leading)
                        Image(systemName: "chevron.forward")
                            .font(.system(size: 12, weight: .bold))
                            .foregroundStyle(.inkFaint)
                    }
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(.isHeader)
                .accessibilityHint("Shows how to do it and how it's gone")
                if isCollapsed {
                    let done = exercise.sets.filter(\.isDone).count
                    Text("\(done) of \(exercise.sets.count) done")
                        .font(.kitaeMono(12, relativeTo: .caption))
                        .foregroundStyle(.inkSoft)
                } else {
                    exerciseDetails(exercise, isSkipped: isSkipped)
                }
            }
            .padding(.leading, 4)
            Spacer(minLength: 8)
            collapseButton(exercise, isCollapsed: isCollapsed)
            exerciseMenu(exercise, isSkipped: isSkipped)
        }
    }

    /// Under the name: the muscles it works, its note, which opens to change it, and whether it's
    /// skipped.
    @ViewBuilder
    private func exerciseDetails(_ exercise: WorkoutExercise, isSkipped: Bool) -> some View {
        if let work = ExerciseMuscles.work(for: exercise.exercise) {
            MuscleLine(work: work)
        }
        if let note = model.exerciseNotes[exercise.id] {
            Button {
                focus = nil
                noteFor = exercise.exercise
            } label: {
                HStack(alignment: .firstTextBaseline, spacing: 6) {
                    Image(systemName: "note.text")
                        .foregroundStyle(.olive)
                    Text(note)
                        .foregroundStyle(.ink)
                        .multilineTextAlignment(.leading)
                        .lineLimit(3)
                }
                .font(.footnote)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel("Note: \(note)")
            .accessibilityHint("Changes the note")
        }
        if isSkipped {
            skippedLine(exercise)
        }
    }

    /// Folds the exercise's sets away, or brings them back. Kept while Kamae runs.
    private func collapseButton(_ exercise: WorkoutExercise, isCollapsed: Bool) -> some View {
        Button {
            focus = nil
            withAnimation(.snappy) {
                if isCollapsed {
                    collapsed.remove(exercise.id)
                } else {
                    collapsed.insert(exercise.id)
                }
            }
        } label: {
            Image(systemName: "chevron.up")
                .font(.system(size: 15, weight: .bold))
                .rotationEffect(.degrees(isCollapsed ? 180 : 0))
                .foregroundStyle(.inkSoft)
                .frame(width: 44, height: 44)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(isCollapsed ? "Show sets of \(exercise.exercise.name)" : "Hide sets of \(exercise.exercise.name)")
    }

    /// Any exercise can be swapped for another in this workout. The day's can be skipped, and the
    /// ones added during the workout taken out again.
    private func exerciseMenu(_ exercise: WorkoutExercise, isSkipped: Bool) -> some View {
        Menu {
            Button("Replace", systemImage: "arrow.left.arrow.right") {
                focus = nil
                replacing = exercise
            }
            if !exercise.isInDay {
                Button("Remove from workout", systemImage: "trash", role: .destructive) {
                    focus = nil
                    removing = exercise
                }
            } else if isSkipped {
                Button("Don't skip", systemImage: "arrow.uturn.backward") {
                    workout.setSkipped(exercise.id, false)
                }
            } else {
                Button("Skip", systemImage: "forward.end") {
                    focus = nil
                    workout.setSkipped(exercise.id, true)
                }
            }
        } label: {
            Image(systemName: "ellipsis")
                .font(.system(size: 17, weight: .bold))
                .foregroundStyle(.inkSoft)
                .frame(width: 44, height: 44)
                .contentShape(.rect)
        }
        .accessibilityLabel("More for \(exercise.exercise.name)")
    }

    /// The labels over the sets, then each set's row, beside what that set was last time.
    @ViewBuilder
    private func setRows(_ exercise: WorkoutExercise, isSkipped: Bool) -> some View {
        let labels = setLabels(for: exercise.sets.map(\.type))
        let lastTime = lastTimeSets(for: exercise.sets.map(\.type), in: workout.lastTimes[exercise.id]?.sets ?? [])
        // A skipped exercise shows only what was done of it.
        let shown = Array(exercise.sets.enumerated()).filter { !isSkipped || $0.element.isDone }
        if !shown.isEmpty {
            SetColumnLabels(isIsometric: exercise.exercise.isIsometric, usesWeight: exercise.exercise.usesWeight,
                            unit: model.weightFormatter.unit, showsLastTime: true)
        }
        ForEach(shown, id: \.element.id) { index, set in
            SetRow(
                set: set,
                label: labels[index],
                isIsometric: exercise.exercise.isIsometric,
                usesWeight: exercise.exercise.usesWeight,
                isBest: workout.bestSetIDs.contains(set.id),
                showsLastTime: true,
                lastTime: lastTime[index],
                formatter: model.weightFormatter,
                focus: $focus,
                onReps: { reps in workout.update(set.id) { $0.reps = reps } },
                onWeight: { kg in
                    workout.update(set.id) { $0.weightKg = kg }
                    changedWeight = set.id
                },
                onToggleDone: {
                    focus = nil
                    workout.toggleDone(set.id)
                },
                onOptions: {
                    focus = nil
                    optionsFor = SetOptionsTarget(id: set.id)
                }
            )
            .swipeToDelete {
                focus = nil
                workout.deleteSet(set.id)
            }
        }
    }

    /// Adds a set under the others, starting as that set was last time (`Workout.addSet`).
    private func addSetButton(_ exercise: WorkoutExercise) -> some View {
        Button {
            focus = nil
            workout.addSet(to: exercise.id)
        } label: {
            HStack(spacing: 6) {
                Image(systemName: "plus")
                    .fontWeight(.bold)
                Text("Add set")
            }
            .font(.subheadline.weight(.semibold))
            .foregroundStyle(.onOliveSoft)
            .frame(maxWidth: .infinity, minHeight: 44)
            .background(.oliveSoft, in: .rect(cornerRadius: 14))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Add a set to \(exercise.exercise.name)")
        .padding(.top, 2)
    }

    /// Under a skipped exercise's name: how many of its sets are left for Finish to keep as
    /// skipped. Tapping it brings them back.
    private func skippedLine(_ exercise: WorkoutExercise) -> some View {
        let left = exercise.sets.filter { !$0.isDone }.count
        return Button {
            workout.setSkipped(exercise.id, false)
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: 6) {
                Image(systemName: "forward.end")
                Text(left == 1 ? "Skipped · 1 set" : "Skipped · \(left) sets")
            }
            .font(.footnote)
            .foregroundStyle(.inkSoft)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityHint("Brings its sets back")
    }

    /// What an empty workout shows until it has an exercise.
    private var emptyHint: some View {
        VStack(alignment: .leading, spacing: 6) {
            Caption(".empty workout")
            Text("Add exercises as you go. Each starts with the sets from the last time you did it.")
                .font(.subheadline)
                .foregroundStyle(.inkSoft)
        }
        .padding(.horizontal, 8)
        .padding(.top, 16)
    }

    /// Adds an exercise to this workout. If the workout has a day, Finish asks whether its sets
    /// join the day for next time.
    private var addExerciseButton: some View {
        Button {
            focus = nil
            addsExercise = true
        } label: {
            HStack(spacing: 8) {
                Image(systemName: "plus")
                    .fontWeight(.semibold)
                Text("Add exercise")
            }
            .font(.body.weight(.semibold))
            .foregroundStyle(.olive)
            .frame(maxWidth: .infinity, minHeight: 54)
            .background(.card, in: .capsule)
            .contentShape(.capsule)
        }
        .buttonStyle(.plain)
        .padding(.top, 8)
    }

    // MARK: Notices

    /// Undo for the set deleted last, for 5 seconds, and a few seconds' word when a change
    /// couldn't be saved (`WorkoutScreen.kt`'s snackbars on Android).
    @ViewBuilder
    private var notices: some View {
        if showsSaveProblem {
            NoticeBar(text: "Couldn't save that change")
                .transition(.move(edge: .bottom).combined(with: .opacity))
                .task(id: workout.saveProblems) {
                    AccessibilityNotification.Announcement("Couldn't save that change").post()
                    guard (try? await Task.sleep(for: .seconds(4))) != nil else { return }
                    showsSaveProblem = false
                }
        }
        if let deleted = workout.deleted {
            NoticeBar(text: "Set deleted") {
                Button("Undo") { workout.undoDelete() }
                    .accessibilityHint("Puts the set back")
            }
            .transition(.move(edge: .bottom).combined(with: .opacity))
            .task(id: deleted.id) {
                AccessibilityNotification.Announcement("Set deleted").post()
                // Leaving the workout keeps it, to count again when the workout's back.
                guard (try? await Task.sleep(for: .seconds(5))) != nil else { return }
                workout.forgetDeleted(deleted.id)
            }
        }
    }

    // MARK: Bottom bar

    private var bottomBar: some View {
        WorkoutBottomLayout {
            if workout.rest.isActive {
                RestTimerBar(workout: workout)
                    .transition(.move(edge: .leading).combined(with: .opacity))
            }
            Button {
                startFinishing()
            } label: {
                // Just the checkmark when the rest timer leaves too little room for the word.
                ViewThatFits(in: .horizontal) {
                    HStack(spacing: 8) {
                        Text("Finish")
                        finishCheckmark
                    }
                    .padding(.horizontal, 8)
                    finishCheckmark
                }
                .font(.kitaeMono(16, relativeTo: .headline, bold: true))
                .frame(maxWidth: .infinity, minHeight: 58)
            }
            .buttonStyle(MauveButtonStyle())
            .accessibilityLabel("Finish")
            .finishQuestions($finishQuestion, workout: workout) { mode, addNewSets in
                model.finishWorkout(mode, addNewSets: addNewSets)
            }
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
        .animation(.snappy, value: workout.rest.isActive)
    }

    private var finishCheckmark: some View {
        Image(systemName: "checkmark")
            .font(.system(size: 15, weight: .bold))
    }

    // MARK: Toolbars

    @ToolbarContentBuilder
    private var mainToolbar: some ToolbarContent {
        ToolbarItem(placement: .topBarLeading) {
            Button("Minimize workout", systemImage: "chevron.down") {
                model.isWorkoutPresented = false
            }
        }
        ToolbarItem(placement: .principal) {
            VStack(spacing: 0) {
                Text(workout.dayName)
                    .font(.kitaeDisplay(24, relativeTo: .headline))
                    .foregroundStyle(.ink)
                HStack(spacing: 0) {
                    Text(timerInterval: workout.startedAt...Date.distantFuture, countsDown: false)
                    Text(" · \(workout.doneCount)/\(workout.setCount) sets")
                }
                .font(.kitaeMono(12, relativeTo: .caption))
                .foregroundStyle(.inkSoft)
            }
            .accessibilityElement(children: .combine)
        }
        ToolbarItemGroup(placement: .topBarTrailing) {
            if let planID = workout.planID {
                Button("Edit \(workout.dayName)", systemImage: "pencil") {
                    editing = model.planEditor(for: PlanEditRoute(planID: planID, dayID: workout.dayID))
                }
            }
            Menu("More", systemImage: "ellipsis") {
                Button("Discard workout", systemImage: "trash", role: .destructive) {
                    confirmsDiscard = true
                }
            }
        }
    }

    /// Steps for the field being typed in, and Done, just above the keyboard. Once a weight is
    /// changed, All remaining above them gives it to the exercise's sets still to do.
    private var keyboardBar: some View {
        SetKeyboardBar(
            editor: workout,
            typing: typing,
            formatter: model.weightFormatter,
            allRemaining: AllRemainingOffer(
                changedWeight: changedWeight,
                onWeightChanged: { changedWeight = $0 },
                remainingLike: { workout.remainingLike($0) },
                apply: { workout.copyWeightToRemaining($0) }
            )
        ) { focus = nil }
    }

    // MARK: Finishing

    /// Asks what to do with sets that weren't done or were added, or finishes straight away.
    private func startFinishing() {
        if let question = FinishQuestion.first(for: workout, startingAnotherDay: false) {
            finishQuestion = question
        } else {
            model.finishWorkout(.keepSkipped, addNewSets: false)
        }
    }

    // MARK: Debug

    private func openDebugScreen() async {
        #if DEBUG
        DebugLaunch.note("workout appeared, screen \(DebugLaunch.screen ?? "none")")
        guard let screen = DebugLaunch.screen, DebugLaunch.consume(screen) else { return }
        try? await Task.sleep(for: .milliseconds(700))
        let firstUnfinished = workout.exercises.flatMap(\.sets).first { !$0.isDone }
        DebugLaunch.note("opening \(screen), first unfinished set \(firstUnfinished?.id ?? -1)")
        switch screen {
        case "typing":
            // The first set of the first exercise with weight: the others have no weight field, and
            // exercises further down aren't drawn until they're scrolled to.
            if let set = workout.exercises.first(where: \.exercise.usesWeight)?.sets.first {
                workout.update(set.id) { $0.weightKg = 18.75 }
                focus = .weight(set.id)
            }
        case "finish":
            startFinishing()
        case "options":
            if let set = firstUnfinished { optionsFor = SetOptionsTarget(id: set.id) }
        case "workoutedit":
            if let planID = workout.planID {
                editing = model.planEditor(for: PlanEditRoute(planID: planID, dayID: workout.dayID))
            }
        default:
            break
        }
        #endif
    }
}

/// A short message above the bottom bar, with an optional button, like Undo.
private struct NoticeBar<Action: View>: View {
    let text: String
    @ViewBuilder var action: () -> Action

    var body: some View {
        HStack(spacing: 12) {
            Text(text)
                .foregroundStyle(.ink)
                .frame(maxWidth: .infinity, alignment: .leading)
            action()
                .font(.body.weight(.semibold))
                .foregroundStyle(.olive)
                .buttonStyle(.plain)
                .frame(minWidth: 44, minHeight: 44)
                .contentShape(.rect)
        }
        .font(.subheadline)
        .padding(.leading, 20)
        .padding(.trailing, 12)
        .frame(minHeight: 48)
        .glassEffect(.regular, in: .capsule)
        .padding(.horizontal, 16)
        .accessibilityElement(children: .contain)
    }
}

extension NoticeBar where Action == EmptyView {
    init(text: String) {
        self.init(text: text) { EmptyView() }
    }
}
