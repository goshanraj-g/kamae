// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// Steps for the field being typed in, and Done, just above the keyboard: −5, −2.5, +2.5 and +5
/// (or the unit's own steps) for a weight, −1 and +1 for reps or seconds. For the workout in
/// progress and for a past one being fixed (`PastWorkoutEditView`). Kitae for Android's
/// `KeyboardBar` in `WorkoutScreen.kt`.
struct SetKeyboardBar<Editor: SetEditing>: View {
    let editor: Editor
    /// The field being typed in.
    let typing: SetField?
    let formatter: WeightFormatter
    let onDone: () -> Void

    var body: some View {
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
        .padding(.horizontal, 16)
        .padding(.bottom, 8)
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
        editor.update(id) { set in
            let shown = unit.fromKilograms(set.weightKg)
            set.weightKg = unit.toKilograms(max(shown + step, 0))
        }
    }
}
