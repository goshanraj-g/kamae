// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// Steps for the field being typed in, and Done, just above the keyboard: −5, −2.5, +2.5 and +5
/// (or the unit's own steps) for a weight, −1 and +1 for reps or seconds. For the workout in
/// progress and for a past one being fixed (`PastWorkoutEditView`). In the workout, once a weight
/// is changed, All remaining above them gives it to the exercise's sets still to do of its type
/// (`allRemaining`); a past workout's sets are all done, so it has none. Kitae for Android's
/// `KeyboardBar` in `WorkoutScreen.kt`.
struct SetKeyboardBar<Editor: SetEditing>: View {
    let editor: Editor
    /// The field being typed in.
    let typing: SetField?
    let formatter: WeightFormatter
    /// All remaining, offered only in the workout in progress.
    let allRemaining: AllRemainingOffer?
    let onDone: () -> Void

    init(editor: Editor, typing: SetField?, formatter: WeightFormatter, allRemaining: AllRemainingOffer? = nil,
         onDone: @escaping () -> Void) {
        self.editor = editor
        self.typing = typing
        self.formatter = formatter
        self.allRemaining = allRemaining
        self.onDone = onDone
    }

    var body: some View {
        VStack(alignment: .trailing, spacing: 8) {
            if case .weight(let id)? = typing, let allRemaining, offersAllRemaining(id, allRemaining) {
                allRemainingButton(id, allRemaining)
            }
            steps
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
    }

    private var steps: some View {
        HStack(spacing: 8) {
            HStack(spacing: 0) {
                switch typing {
                case .weight(let id)?:
                    ForEach(formatter.unit.steps, id: \.self) { step in
                        stepButton((step < 0 ? "−" : "+") + stepNumber(abs(step))) { changeWeight(id, by: step) }
                            .accessibilityLabel("\(step < 0 ? "Minus" : "Plus") \(stepNumber(abs(step))) \(formatter.unit.symbol)")
                    }
                case .reps(let id)?:
                    let isHeld = editor.exercise(containing: id)?.exercise.isIsometric ?? false
                    stepButton("−1") { editor.update(id) { $0.reps = max($0.reps - 1, 0) } }
                        .accessibilityLabel(isHeld ? "One second less" : "One rep less")
                    stepButton("+1") { editor.update(id) { $0.reps += 1 } }
                        .accessibilityLabel(isHeld ? "One second more" : "One rep more")
                case nil:
                    EmptyView()
                }
            }
            .padding(.horizontal, 4)
            .glassEffect(.regular.interactive(), in: .capsule)

            Spacer(minLength: 0)

            Button(action: onDone) {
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
    private func offersAllRemaining(_ id: WorkoutSet.ID, _ offer: AllRemainingOffer) -> Bool {
        guard offer.changedWeight == id, let set = editor.set(id) else { return false }
        return offer.remainingLike(id).contains { abs($0.weightKg - set.weightKg) >= 0.0001 }
    }

    /// Gives the set's weight to its exercise's sets still to do of its type
    /// (`WorkoutScreen.kt`'s `KeyboardBar` on Android).
    private func allRemainingButton(_ id: WorkoutSet.ID, _ offer: AllRemainingOffer) -> some View {
        Button {
            offer.apply(id)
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
        let separator = formatter.decimals.separator(for: formatter.locale)
        return "\(Int(size))\(separator)\(Int((size * 10).rounded()) % 10)"
    }

    private func changeWeight(_ id: WorkoutSet.ID, by step: Double) {
        let unit = formatter.unit
        allRemaining?.onWeightChanged(id)
        editor.update(id) { set in
            let shown = unit.fromKilograms(set.weightKg)
            set.weightKg = unit.toKilograms(max(shown + step, 0))
        }
    }
}

/// What the keyboard bar needs to offer All remaining in the workout in progress: the set whose
/// weight was changed last, which sets would take its weight (`Workout.remainingLike`), and how
/// to give it to them (`Workout.copyWeightToRemaining`).
struct AllRemainingOffer {
    let changedWeight: WorkoutSet.ID?
    /// Called when a step changes a set's weight, so that set becomes `changedWeight`.
    let onWeightChanged: (WorkoutSet.ID) -> Void
    let remainingLike: (WorkoutSet.ID) -> [WorkoutSet]
    let apply: (WorkoutSet.ID) -> Void
}
