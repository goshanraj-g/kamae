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

    /// The field being typed in. The focus can stay on a field for good when its set is deleted, so
    /// one whose set is gone doesn't count.
    private var typing: SetField? {
        switch focus {
        case .reps(let id)?, .weight(let id)?: workout.set(id) == nil ? nil : focus
        case nil: nil
        }
    }

    // MARK: Exercises and sets

    private func exerciseSection(_ exercise: WorkoutExercise) -> some View {
        let labels = setLabels(for: exercise.sets.map(\.type))
        let lastTime = lastTimeLine(of: exercise)
        // A skipped exercise shows only what was done of it.
        let isSkipped = workout.skipped.contains(exercise.id)
        let shown = Array(exercise.sets.enumerated()).filter { !isSkipped || $0.element.isDone }
        return VStack(alignment: .leading, spacing: 6) {
            HStack {
                VStack(alignment: .leading, spacing: 3) {
                    // The name, and under it what it was last time, open the exercise's page.
                    NavigationLink(value: AppRoute.exercise(exercise.id)) {
                        VStack(alignment: .leading, spacing: 2) {
                            HStack(alignment: .firstTextBaseline, spacing: 6) {
                                Text(exercise.exercise.name)
                                    .font(.kitaeDisplay(26, relativeTo: .title2))
                                    .foregroundStyle(.olive)
                                    .multilineTextAlignment(.leading)
                                Image(systemName: "chevron.forward")
                                    .font(.system(size: 12, weight: .bold))
                                    .foregroundStyle(.inkFaint)
                            }
                            if let lastTime {
                                Text("Last · \(lastTime.date) · \(lastTime.sets)")
                                    .font(.kitaeMono(12, relativeTo: .caption))
                                    .foregroundStyle(.inkSoft)
                                    .multilineTextAlignment(.leading)
                                    .lineLimit(2)
                            }
                        }
                        .contentShape(.rect)
                    }
                    .buttonStyle(.plain)
                    .accessibilityLabel(exercise.exercise.name)
                    .accessibilityValue(lastTime.map { "Last time \($0.date): \($0.sets)" } ?? "")
                    .accessibilityAddTraits(.isHeader)
                    .accessibilityHint("Shows how to do it and how it's gone")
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
                Spacer()
                // Any exercise can be swapped for another in this workout. The day's can be
                // skipped, and the ones added during the workout taken out again.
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
                Button {
                    focus = nil
                    workout.addSet(to: exercise.id)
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

            ForEach(shown, id: \.element.id) { index, set in
                SetRow(
                    set: set,
                    label: labels[index],
                    isIsometric: exercise.exercise.isIsometric,
                    usesWeight: exercise.exercise.usesWeight,
                    isBest: workout.bestSetIDs.contains(set.id),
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
    }

    /// What the exercise was the last time it was done, in another workout: its day, like
    /// "Dec 24", and its sets, like "3 × 8 · 80.0 kg". nil the first time it's done.
    private func lastTimeLine(of exercise: WorkoutExercise) -> (date: String, sets: String)? {
        guard let last = workout.lastTimes[exercise.id], !last.sets.isEmpty else { return nil }
        let sets = model.weightFormatter.setsSummary(last.sets, isIsometric: exercise.exercise.isIsometric,
                                                     usesWeight: exercise.exercise.usesWeight)
        return (HistoryDates.dayAndMonth(last.date), sets)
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
        VStack(alignment: .trailing, spacing: 8) {
            if case .weight(let id)? = typing, offersAllRemaining(id) {
                allRemainingButton(id)
            }
            keyboardSteps
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    private var keyboardSteps: some View {
        HStack(spacing: 8) {
            HStack(spacing: 0) {
                switch typing {
                case .weight(let id)?:
                    ForEach(model.weightFormatter.unit.steps, id: \.self) { step in
                        stepButton((step < 0 ? "−" : "+") + stepNumber(abs(step))) { changeWeight(id, by: step) }
                            .accessibilityLabel("\(step < 0 ? "Minus" : "Plus") \(stepNumber(abs(step))) \(model.weightFormatter.unit.symbol)")
                    }
                case .reps(let id)?:
                    let isHeld = workout.exercise(containing: id)?.exercise.isIsometric ?? false
                    stepButton("−1") { workout.update(id) { $0.reps = max($0.reps - 1, 0) } }
                        .accessibilityLabel(isHeld ? "One second less" : "One rep less")
                    stepButton("+1") { workout.update(id) { $0.reps += 1 } }
                        .accessibilityLabel(isHeld ? "One second more" : "One rep more")
                case nil:
                    EmptyView()
                }
            }
            .padding(.horizontal, 4)
            .glassEffect(.regular.interactive(), in: .capsule)

            Spacer(minLength: 0)

            Button {
                focus = nil
            } label: {
                Text("Done")
                    .font(.body.weight(.semibold))
                    .foregroundStyle(.olive)
                    .padding(.horizontal, 20)
                    .frame(minHeight: 48)
                    .contentShape(.capsule)
            }
            .buttonStyle(.plain)
            .glassEffect(.regular.interactive(), in: .capsule)
        }
    }

    /// Whether All remaining would change anything: the set's weight was just changed, and a set
    /// it would go to has another weight.
    private func offersAllRemaining(_ id: WorkoutSet.ID) -> Bool {
        guard changedWeight == id, let set = workout.set(id) else { return false }
        return workout.remainingLike(id).contains { abs($0.weightKg - set.weightKg) >= 0.0001 }
    }

    /// Gives the set's weight to its exercise's sets still to do of its type
    /// (`WorkoutScreen.kt`'s `KeyboardBar` on Android).
    private func allRemainingButton(_ id: WorkoutSet.ID) -> some View {
        Button {
            workout.copyWeightToRemaining(id)
        } label: {
            Label("All remaining", systemImage: "arrow.down.to.line")
                .font(.subheadline.weight(.semibold))
                .foregroundStyle(.olive)
                .padding(.horizontal, 16)
                .frame(minHeight: 44)
                .contentShape(.capsule)
        }
        .buttonStyle(.plain)
        .glassEffect(.regular.interactive(), in: .capsule)
        .accessibilityLabel("Use this weight for the remaining sets")
        .accessibilityHint("Sets already done and warm-ups keep theirs")
    }

    private func stepButton(_ title: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            Text(title)
                .font(.kitaeMono(15, relativeTo: .body))
                .foregroundStyle(.ink)
                .frame(minWidth: 52, minHeight: 48)
                .contentShape(.rect)
        }
        .buttonStyle(.plain)
    }

    /// 5 or 2.5, written with the decimal separator from Settings.
    private func stepNumber(_ size: Double) -> String {
        if size == size.rounded() { return "\(Int(size))" }
        let formatter = model.weightFormatter
        let separator = formatter.decimals.separator(for: formatter.locale)
        return "\(Int(size))\(separator)\(Int((size * 10).rounded()) % 10)"
    }

    private func changeWeight(_ id: WorkoutSet.ID, by step: Double) {
        let unit = model.weightFormatter.unit
        changedWeight = id
        workout.update(id) { set in
            let shown = unit.fromKilograms(set.weightKg)
            set.weightKg = unit.toKilograms(max(shown + step, 0))
        }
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
