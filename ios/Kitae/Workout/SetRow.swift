// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import SwiftUI

/// Which field has the keyboard: a set's reps or its weight.
enum SetField: Hashable {
    case reps(WorkoutSet.ID)
    case weight(WorkoutSet.ID)
}

/// The widths of a set's cells, which `SetRow` and `SetColumnLabels` share so each label sits
/// over its cells (Kitae for Android's `SetColumns`).
enum SetColumns {
    /// The cell that shows the set's type and what it was last time, and opens its options.
    static let lastTime: CGFloat = 84
    /// The same cell without last time, as a past workout being fixed shows it.
    static let options: CGFloat = 40
    /// Reps, or seconds, beside a weight.
    static let reps: CGFloat = 72
    static let done: CGFloat = 44
    static let spacing: CGFloat = 8
    static let height: CGFloat = 44
    /// Around the cells, inside the row's fill once the set is done.
    static let inset: CGFloat = 4
}

/// One set in the workout, on one line: a cell with its type's letter, like W, and what it was
/// last time, like "80 × 8" or "--", which opens its options; its weight, left out for exercises
/// that don't use any; its reps, or seconds for a hold; and the done button. Its fields start as
/// last time's values, so a repeat is one tick, and a done set's row fills with olive. A done set
/// that's a new best says so, small, under its weight. A past workout being fixed shows no last
/// time, so its cell shows only the letter (Kitae for Android's `SetRow`).
struct SetRow: View {
    let set: WorkoutSet
    let label: String
    let isIsometric: Bool
    let usesWeight: Bool
    /// Done, and one of its exercise's new bests so far (`Workout.bestSetIDs`).
    var isBest = false
    /// Whether to show `lastTime` in the first cell. A past workout being fixed doesn't.
    var showsLastTime = false
    /// What this set was last time (`lastTimeSets`), nil if it wasn't done then.
    var lastTime: SetDraft? = nil
    let formatter: WeightFormatter
    var focus: FocusState<SetField?>.Binding
    let onReps: (Int) -> Void
    let onWeight: (Double) -> Void
    let onToggleDone: () -> Void
    let onOptions: () -> Void

    @State private var repsText = ""
    @State private var weightText = ""

    var body: some View {
        HStack(spacing: SetColumns.spacing) {
            optionsCell
            if usesWeight {
                field("Weight in \(formatter.unit.spokenName.lowercased())", text: $weightText, keyboard: .decimalPad,
                      value: .weight(set.id), badge: isBest && set.isDone ? "new best" : nil)
            }
            field(isIsometric ? "Seconds" : "Reps", text: $repsText, keyboard: .numberPad, value: .reps(set.id))
                .frame(width: usesWeight ? SetColumns.reps : nil)
            doneButton
        }
        .padding(SetColumns.inset)
        .background(set.isDone ? Color.oliveSoft : Color.clear, in: .rect(cornerRadius: 16))
        .animation(.easeOut(duration: 0.15), value: set.isDone)
        .onAppear {
            repsText = "\(set.reps)"
            weightText = formatter.string(kilograms: set.weightKg)
        }
        .onChange(of: set.reps) { _, reps in
            if Int(repsText) != reps { repsText = "\(reps)" }
        }
        .onChange(of: set.weightKg) { _, kg in
            if let typed = formatter.kilograms(from: weightText), abs(typed - kg) < 0.0001 { return }
            weightText = formatter.string(kilograms: kg)
        }
        .onChange(of: repsText) { _, text in
            if let reps = Int(text), reps >= 0, reps != set.reps { onReps(reps) }
        }
        .onChange(of: weightText) { _, text in
            if let kg = formatter.kilograms(from: text), abs(kg - set.weightKg) >= 0.0001 { onWeight(kg) }
        }
        .onChange(of: focus.wrappedValue) { old, _ in
            // Tidy what was typed once the field loses the keyboard.
            if old == .reps(set.id), Int(repsText) == nil { repsText = "\(set.reps)" }
            if old == .weight(set.id) { weightText = formatter.string(kilograms: set.weightKg) }
        }
    }

    /// The set's type's letter, when it isn't a standard set, and what it was last time, in a
    /// muted cell that opens the set's options. VoiceOver reads last time as its value.
    private var optionsCell: some View {
        Button(action: onOptions) {
            HStack(spacing: 4) {
                if let letter = set.type.letter {
                    Text(letter)
                        .font(.kitaeMono(11, relativeTo: .caption2, bold: true))
                        .foregroundStyle(set.isDone ? Color.onOliveSoft : Color.olive)
                }
                if showsLastTime {
                    Text(formatter.lastSet(lastTime, isIsometric: isIsometric, usesWeight: usesWeight))
                        .font(.kitaeMono(13, relativeTo: .footnote))
                        .foregroundStyle(set.isDone ? Color.onOliveSoft : Color.inkSoft)
                        .lineLimit(1)
                        .minimumScaleFactor(0.6)
                } else if set.type.letter == nil {
                    // Something to tap for a standard set's options.
                    Image(systemName: "ellipsis")
                        .font(.system(size: 13, weight: .bold))
                        .foregroundStyle(set.isDone ? Color.onOliveSoft : Color.inkFaint)
                }
            }
            .padding(.horizontal, 4)
            .frame(width: showsLastTime ? SetColumns.lastTime : SetColumns.options, height: SetColumns.height)
            .background(set.isDone ? Color.clear : Color.field.opacity(0.5), in: .rect(cornerRadius: 12))
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Set \(label) options")
        .accessibilityValue(showsLastTime ? formatter.spokenLastSet(lastTime, isIsometric: isIsometric, usesWeight: usesWeight) : "")
    }

    private var doneButton: some View {
        Button(action: onToggleDone) {
            Image(systemName: "checkmark")
                .font(.system(size: 17, weight: set.isDone ? .bold : .semibold))
                .frame(width: SetColumns.done, height: SetColumns.done)
                .background(set.isDone ? Color.olive : Color.field, in: .circle)
                .foregroundStyle(set.isDone ? Color.onOlive : Color.inkSoft)
        }
        .buttonStyle(.plain)
        .accessibilityLabel(set.isDone ? (isBest ? "Set \(label) done, a new best" : "Set \(label) done") : "Mark set \(label) done")
        .accessibilityAddTraits(set.isDone ? .isSelected : [])
    }

    /// A number to type in, centred in its cell, with `badge` small under it. Its column's
    /// label says what it is, so `name` is only for VoiceOver. On a done set it sits on the
    /// row's fill.
    private func field(_ name: String, text: Binding<String>, keyboard: UIKeyboardType, value: SetField,
                       badge: String? = nil) -> some View {
        let isFocused = focus.wrappedValue == value
        return VStack(spacing: 0) {
            TextField("0", text: text)
                .font(.kitaeMono(17, relativeTo: .body))
                .multilineTextAlignment(.center)
                .keyboardType(keyboard)
                .focused(focus, equals: value)
                .accessibilityLabel(name)
            if let badge {
                // The set is done, so it sits on olive-soft, like the set's own numbers.
                Label(badge, systemImage: "star.fill")
                    .labelStyle(BadgeLabelStyle())
                    .font(.kitaeMono(9, relativeTo: .caption2))
                    .fontWeight(.bold)
                    .foregroundStyle(.onOliveSoft)
                    .lineLimit(1)
                    .transition(.opacity)
            }
        }
        .animation(.easeOut(duration: 0.2), value: badge)
        .padding(.horizontal, 8)
        .frame(maxWidth: .infinity, minHeight: SetColumns.height)
        .background(set.isDone ? Color.clear : Color.field, in: .rect(cornerRadius: 12))
        .foregroundStyle(set.isDone ? Color.onOliveSoft : Color.ink)
        .overlay {
            if isFocused {
                RoundedRectangle(cornerRadius: 12).strokeBorder(.olive, lineWidth: 2)
            }
        }
        .contentShape(.rect)
        .onTapGesture { focus.wrappedValue = value }
        .accessibilityElement(children: .combine)
    }
}

/// The labels over an exercise's sets, one over each of `SetRow`'s cells: PREV for last time,
/// the weight's unit, REPS or SEC, and a check over the done buttons. VoiceOver skips them, as
/// each cell says what it is (Kitae for Android's `SetColumnLabels`).
struct SetColumnLabels: View {
    let isIsometric: Bool
    let usesWeight: Bool
    let unit: WeightUnit
    var showsLastTime = false

    var body: some View {
        HStack(spacing: SetColumns.spacing) {
            Text(showsLastTime ? "PREV" : "")
                .frame(width: showsLastTime ? SetColumns.lastTime : SetColumns.options)
            if usesWeight {
                Text(unit.symbol.uppercased())
                    .frame(maxWidth: .infinity)
            }
            Text(isIsometric ? "SEC" : "REPS")
                .frame(width: usesWeight ? SetColumns.reps : nil)
                .frame(maxWidth: usesWeight ? nil : .infinity)
            Image(systemName: "checkmark")
                .font(.system(size: 10, weight: .bold))
                .frame(width: SetColumns.done)
        }
        .font(.kitaeMono(10, relativeTo: .caption2, bold: true))
        .tracking(0.8)
        .foregroundStyle(.inkSoft)
        .lineLimit(1)
        .padding(.horizontal, SetColumns.inset)
        .accessibilityHidden(true)
    }
}

/// A small star before a few words, as the set's "new best" shows.
private struct BadgeLabelStyle: LabelStyle {
    func makeBody(configuration: Configuration) -> some View {
        HStack(spacing: 3) {
            configuration.icon
                .imageScale(.small)
            configuration.title
        }
    }
}
