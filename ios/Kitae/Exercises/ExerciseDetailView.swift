// Kitae for iPhone
// SPDX-License-Identifier: GPL-3.0-or-later

import Charts
import Foundation
import SwiftUI

/// What an exercise's page shows.
struct ExercisePage {
    var exercise: Exercise
    /// Newest first.
    var history: [ExerciseSession]
    /// Every workout's best, which decides what the page shows around the chart.
    var overall: ExerciseProgress
    var records: ExerciseRecords
    /// The range the chart opens on: three months, or further back when that has too few
    /// workouts for a line.
    var openingRange: ExerciseProgress.Range

    init(exercise: Exercise, history: [ExerciseSession], today: Int) {
        self.exercise = exercise
        self.history = history
        overall = ExerciseProgress(history: history, isIsometric: exercise.isIsometric, usesWeight: exercise.usesWeight,
                                   assisted: exercise.isAssisted)
        records = ExerciseRecords(history: history, assisted: exercise.isAssisted)
        openingRange = ExerciseProgress.openingRange(history: history, today: today)
    }

    /// The chart's line: `metric` over `range`, counted back from `today`.
    func progress(_ metric: ExerciseProgress.Metric, _ range: ExerciseProgress.Range, today: Int) -> ExerciseProgress {
        ExerciseProgress(history: history, isIsometric: exercise.isIsometric, usesWeight: exercise.usesWeight,
                         assisted: exercise.isAssisted, metric: metric, range: range, today: today)
    }

    /// Lifts with weight show their best weight at each rep count; holds and reps alone don't.
    var showsRepRecords: Bool {
        overall.measure.isWeight && !exercise.isIsometric && !records.byReps.isEmpty
    }

    /// A record in the row under the chart.
    nonisolated enum Record: Hashable, Sendable {
        case heaviest, leastHelp, estimatedMax, mostReps, longestHold, workouts
    }

    /// The two records that matter most for the exercise: the heaviest set and the estimated
    /// one-rep max for a lift, the least help and the most reps on an assisted machine, and the
    /// most reps or longest hold and the workouts without weight. None before the first workout.
    var headlineRecords: [Record] {
        guard !history.isEmpty else { return [] }
        let most: Record = exercise.isIsometric ? .longestHold : .mostReps
        switch overall.measure {
        case .weight:
            var shown: [Record] = records.best == nil ? [] : [.heaviest]
            if overall.metrics.contains(.estimatedMax), bestEstimatedMax != nil {
                shown.append(.estimatedMax)
            } else if records.mostReps != nil {
                shown.append(most)
            }
            return shown
        case .help:
            return (records.best == nil ? [] : [.leastHelp]) + (records.mostReps == nil ? [] : [most])
        case .reps, .seconds:
            return (records.mostReps == nil ? [] : [most]) + [.workouts]
        }
    }

    /// The highest estimated one-rep max of any working set, in kilograms.
    var bestEstimatedMax: Double? {
        history.flatMap(\.sets).compactMap { estimatedMax($0) }.max()
    }

    /// The rows that open on the page before anyone taps them: How to, for an exercise never done.
    func opensFolded(_ fold: ExerciseFold) -> Bool {
        fold == .howTo && history.isEmpty
    }
}

/// A row of an exercise's page that's closed until it's tapped.
nonisolated enum ExerciseFold: Hashable, Sendable {
    case bestByReps, howTo, recent
}

/// An exercise's page: its name and muscles, how it's gone lately and its best sets, then
/// rows that open to its best at each rep count, how to do it, and the workouts it was in.
struct ExerciseDetailView: View {
    let id: Exercise.ID

    @Environment(AppModel.self) private var model
    @Environment(\.dismiss) private var dismiss
    @State private var page: ExercisePage?
    @State private var hasLoaded = false
    @State private var isEditing = false
    @State private var isWritingNote = false
    /// What the chart follows, and how far back; nil opens on the page's own range.
    @State private var metric: ExerciseProgress.Metric = .best
    @State private var range: ExerciseProgress.Range?
    /// The rows opened or closed while the page is open; the others are as the page opens them.
    @State private var folds: [ExerciseFold: Bool] = [:]
    @State private var showsMoreRecent = false

    /// How many of the exercise's workouts are listed, at first and after Show more.
    private static let recentCount = 3
    private static let moreRecentCount = 10

    var body: some View {
        ScrollView {
            if let page {
                VStack(alignment: .leading, spacing: 0) {
                    header(page)
                    if page.history.isEmpty {
                        Text("Its progress shows here after your first workout with it.")
                            .font(.callout)
                            .foregroundStyle(.inkSoft)
                            .fixedSize(horizontal: false, vertical: true)
                            .padding(.horizontal, 24)
                            .padding(.top, 20)
                    } else {
                        if page.overall.points.count > 1 {
                            progressCard(page)
                                .padding(.top, 20)
                        }
                        recordTiles(page)
                            .padding(.top, page.overall.points.count > 1 ? 10 : 20)
                    }
                    foldedRows(page)
                        .padding(.top, 20)
                }
                .padding(.bottom, 24)
            }
        }
        .scrollIndicators(.hidden)
        .background(Color.paper)
        .overlay {
            if hasLoaded, page == nil {
                ContentUnavailableView("This exercise no longer exists", systemImage: "dumbbell")
            }
        }
        .navigationBarTitleDisplayMode(.inline)
        .toolbar {
            if let page {
                ToolbarItem(placement: .topBarTrailing) {
                    menu(page)
                }
            }
        }
        .sheet(isPresented: $isEditing) {
            if let exercise = page?.exercise {
                ExerciseEditor(exercise: exercise, onDelete: { dismiss() })
                    .environment(model)
            }
        }
        .sheet(isPresented: $isWritingNote) {
            if let exercise = page?.exercise {
                ExerciseNoteSheet(exercise: exercise, note: model.exerciseNotes[exercise.id])
                    .environment(model)
            }
        }
        .task(id: model.historyRevision) { load() }
    }

    // MARK: Header

    /// The name, its muscle group and rest, the muscles it works, and its note when it has one.
    private func header(_ page: ExercisePage) -> some View {
        let exercise = page.exercise
        return VStack(alignment: .leading, spacing: 10) {
            Text(exercise.name)
                .font(.kitaeDisplay(54))
                .foregroundStyle(.olive)
                .lineLimit(3)
                .minimumScaleFactor(0.5)
                .fixedSize(horizontal: false, vertical: true)
                .accessibilityAddTraits(.isHeader)
            Text(groupLine(exercise))
                .font(.kitaeMono(13, relativeTo: .footnote))
                .foregroundStyle(.inkSoft)
            if let work = ExerciseMuscles.work(for: exercise) {
                muscles(work)
            }
            if let note = model.exerciseNotes[exercise.id] {
                noteLine(note)
            }
        }
        .padding(.horizontal, 24)
        .padding(.top, 8)
    }

    /// "Chest · rest 2:00 · held".
    private func groupLine(_ exercise: Exercise) -> String {
        var parts = [exercise.muscle?.name ?? exercise.target,
                     "rest \(restSetting(seconds: exercise.restSeconds ?? model.defaultRestSeconds))"]
        if exercise.isIsometric {
            parts.append("held")
        }
        return parts.joined(separator: " · ")
    }

    /// A small muscle map, front and back, beside "Works most: Chest · Helps: Triceps".
    private func muscles(_ work: MuscleWork) -> some View {
        HStack(alignment: .center, spacing: 12) {
            if let map = ExerciseMuscles.map {
                HStack(spacing: 2) {
                    MuscleFigure(map: map, side: .front, work: work)
                    MuscleFigure(map: map, side: .back, work: work)
                }
                .frame(width: 2 * Self.figureHeight * map.width / map.height + 2, height: Self.figureHeight)
            }
            Text(work.line)
                .font(.footnote)
                .foregroundStyle(.ink)
                .fixedSize(horizontal: false, vertical: true)
                .frame(maxWidth: .infinity, alignment: .leading)
        }
        .accessibilityElement(children: .ignore)
        .accessibilityLabel(work.spoken)
    }

    /// How tall each side of the small muscle map is.
    private static let figureHeight = 76.0

    /// The exercise's note, a small line under its name that opens to change it.
    private func noteLine(_ note: String) -> some View {
        Button {
            isWritingNote = true
        } label: {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Image(systemName: "note.text")
                    .foregroundStyle(.olive)
                Text(note)
                    .font(.callout)
                    .foregroundStyle(.ink)
                    .multilineTextAlignment(.leading)
                    .fixedSize(horizontal: false, vertical: true)
            }
            .frame(minHeight: 44, alignment: .leading)
            .contentShape(.rect)
        }
        .buttonStyle(.plain)
        .accessibilityLabel("Note: \(note)")
        .accessibilityHint("Changes the note")
    }

    /// Edit, the note, and the reference link, in the bar's menu.
    private func menu(_ page: ExercisePage) -> some View {
        let hasNote = model.exerciseNotes[page.exercise.id] != nil
        return Menu {
            Button("Edit", systemImage: "pencil") { isEditing = true }
            Button(hasNote ? "Change the note" : "Add a note", systemImage: hasNote ? "note.text" : "square.and.pencil") {
                isWritingNote = true
            }
            if let url = page.exercise.referenceURL {
                Link(destination: url) {
                    Label("See it done", systemImage: "arrow.up.right")
                }
            }
        } label: {
            Label("More", systemImage: "ellipsis")
        }
    }

    // MARK: Folded rows

    /// Best by reps, How to and Recent workouts, each closed until it's tapped.
    private func foldedRows(_ page: ExercisePage) -> some View {
        VStack(spacing: 10) {
            if page.showsRepRecords {
                fold(.bestByReps, of: page, title: page.overall.measure == .help ? "Least help by reps" : "Best by reps") {
                    repRecords(page)
                }
            }
            fold(.howTo, of: page, title: "How to") {
                howTo(page.exercise)
            }
            if !page.history.isEmpty {
                fold(.recent, of: page, title: "Recent workouts") {
                    recent(page)
                }
            }
        }
    }

    private func isOpen(_ fold: ExerciseFold, of page: ExercisePage) -> Bool {
        if let open = folds[fold] { return open }
        #if DEBUG
        // `-KitaeScreen howto` opens on How to.
        if fold == .howTo, DebugLaunch.screen == "howto" { return true }
        #endif
        return page.opensFolded(fold)
    }

    /// A card with `title` that opens to show `content` when it's tapped, and closes again.
    private func fold<Content: View>(_ fold: ExerciseFold, of page: ExercisePage, title: String,
                                      @ViewBuilder content: () -> Content) -> some View {
        let open = isOpen(fold, of: page)
        return VStack(alignment: .leading, spacing: 0) {
            Button {
                withAnimation(.snappy) { folds[fold] = !open }
            } label: {
                HStack(spacing: 10) {
                    Text(title)
                        .font(.body.weight(.semibold))
                        .foregroundStyle(.ink)
                    Spacer(minLength: 8)
                    Image(systemName: "chevron.down")
                        .font(.footnote.weight(.semibold))
                        .foregroundStyle(.inkFaint)
                        .rotationEffect(.degrees(open ? 180 : 0))
                        .accessibilityHidden(true)
                }
                .padding(.horizontal, 16)
                .frame(minHeight: 56)
                .contentShape(.rect)
            }
            .buttonStyle(.plain)
            .accessibilityLabel(title)
            .accessibilityValue(open ? "Open" : "Closed")
            .accessibilityHint(open ? "Closes it" : "Opens it")
            if open {
                content()
                    .padding(.horizontal, 16)
                    .padding(.bottom, 16)
            }
        }
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(.card, in: .rect(cornerRadius: 22))
        .padding(.horizontal, 16)
    }

    // MARK: Progress

    private func progressCard(_ page: ExercisePage) -> some View {
        let today = EpochDay.of(.now)
        let shown = range ?? page.openingRange
        let progress = page.progress(metric, shown, today: today)
        let values = progress.points.map { display($0.value, progress.measure) }
        return VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline, spacing: 8) {
                Caption(caption(progress), size: 12)
                Spacer(minLength: 8)
                Text(changeLabel(progress))
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.olive)
            }
            if progress.metrics.count > 1 {
                ChoiceBar(
                    title: "Chart",
                    selection: Binding(get: { progress.metric }, set: { metric = $0 }),
                    choices: progress.metrics,
                    name: { $0 == .estimatedMax ? "Est. 1RM" : "Heaviest set" },
                    spokenName: { $0 == .estimatedMax ? "Estimated one-rep max" : "Heaviest set" }
                )
            }
            if progress.points.count > 1 {
                // Placed by their days, so a gap in training shows as one.
                ProgressChart(values: values, minimumStep: progress.measure.isWeight ? 0.5 : 1,
                              positions: progress.points.map { Double($0.date) }) { value in
                    axisLabel(value, progress)
                }
                .frame(height: 132)
                .accessibilityElement()
                .accessibilityLabel(chartDescription(progress))
                if let first = progress.points.first, let last = progress.points.last {
                    HStack {
                        Text(HistoryDates.dayAndMonth(first.date))
                        Spacer()
                        Text(HistoryDates.dayAndMonth(last.date))
                    }
                    .font(.kitaeMono(10, relativeTo: .caption2))
                    .foregroundStyle(.inkSoft)
                    .accessibilityHidden(true)
                }
            } else {
                Text("Too few workouts in this range to draw a line.")
                    .font(.callout)
                    .foregroundStyle(.inkSoft)
                    .frame(maxWidth: .infinity, minHeight: 132)
            }
            ChoiceBar(
                title: "Range",
                selection: Binding(get: { shown }, set: { range = $0 }),
                choices: ExerciseProgress.Range.allCases,
                name: rangeName,
                spokenName: spokenRange
            )
        }
        .padding(.horizontal, 16)
        .padding(.top, 16)
        .padding(.bottom, 12)
        .background(.card, in: .rect(cornerRadius: 24))
        .padding(.horizontal, 16)
    }

    private func rangeName(_ range: ExerciseProgress.Range) -> String {
        switch range {
        case .oneMonth: "1M"
        case .threeMonths: "3M"
        case .sixMonths: "6M"
        case .oneYear: "1Y"
        case .all: "All"
        }
    }

    private func spokenRange(_ range: ExerciseProgress.Range) -> String {
        switch range {
        case .oneMonth: "One month"
        case .threeMonths: "Three months"
        case .sixMonths: "Six months"
        case .oneYear: "One year"
        case .all: "All time"
        }
    }

    private func caption(_ progress: ExerciseProgress) -> String {
        ".\(measureName(progress))"
    }

    private func measureName(_ progress: ExerciseProgress) -> String {
        switch progress.measure {
        case .weight: progress.metric == .estimatedMax ? "estimated 1RM" : "heaviest set"
        case .help: "least help"
        case .reps: "most reps"
        case .seconds: "longest hold"
        }
    }

    /// A value in the unit people see: pounds when Settings says so.
    private func display(_ value: Double, _ measure: ExerciseProgress.Measure) -> Double {
        measure.isWeight ? model.weightFormatter.unit.fromKilograms(value) : value
    }

    private func axisLabel(_ value: Double, _ progress: ExerciseProgress) -> String {
        if progress.measure == .seconds { return "\(Int(value.rounded()))s" }
        if value == value.rounded() { return "\(Int(value))" }
        // An estimate is only good to a tenth.
        if progress.metric == .estimatedMax { return model.weightFormatter.tenthsOrWhole(value) }
        return model.weightFormatter.number(value)
    }

    /// "+7.5 kg since August", or on an assisted machine "5 kg less help since August".
    private func changeLabel(_ progress: ExerciseProgress) -> String {
        guard let first = progress.points.first, let last = progress.points.last, progress.points.count > 1 else { return "" }
        let since = sinceLabel(first.date, last.date)
        let change = display(progress.change, progress.measure)
        guard abs(change) >= 0.01 else { return "No change since \(since)" }
        let amount: String
        switch progress.measure {
        case .weight, .help:
            let number = progress.metric == .estimatedMax
                ? model.weightFormatter.tenthsOrWhole(abs(change))
                : model.weightFormatter.number(abs(change))
            amount = "\(number) \(model.weightFormatter.unit.symbol)"
        case .reps:
            amount = counted(Int(abs(change).rounded()), "rep", "reps")
        case .seconds:
            amount = "\(Int(abs(change).rounded()))s"
        }
        if progress.measure == .help {
            return "\(amount) \(change < 0 ? "less" : "more") help since \(since)"
        }
        let sign = change > 0 ? "+" : "−"
        return "\(sign)\(amount) since \(since)"
    }

    /// "August", or "Oct 3" when the chart starts in the month it ends.
    private func sinceLabel(_ first: Int, _ last: Int) -> String {
        let start = HistoryDates.yearAndMonth(first)
        if start == HistoryDates.yearAndMonth(last) {
            return HistoryDates.dayAndMonth(first)
        }
        return HistoryDates.monthTitle(year: start.year, month: start.month, today: EpochDay.of(.now))
    }

    /// "Your heaviest set went from 15 kg on Aug 3 to 22.5 kg on Oct 7".
    private func chartDescription(_ progress: ExerciseProgress) -> String {
        guard let first = progress.points.first, let last = progress.points.last else { return "" }
        let unit = progress.measure.isWeight ? " \(model.weightFormatter.unit.symbol)" : ""
        let from = axisLabel(display(first.value, progress.measure), progress)
        let to = axisLabel(display(last.value, progress.measure), progress)
        return "Your \(measureName(progress)) went from \(from)\(unit) on \(HistoryDates.dayAndMonth(first.date)) to \(to)\(unit) on \(HistoryDates.dayAndMonth(last.date))"
    }

    // MARK: Best sets

    /// The records that matter most for the exercise, side by side.
    private func recordTiles(_ page: ExercisePage) -> some View {
        HStack(spacing: 10) {
            ForEach(page.headlineRecords, id: \.self) { record in
                recordTile(record, of: page)
            }
        }
        .padding(.horizontal, 16)
    }

    @ViewBuilder
    private func recordTile(_ record: ExercisePage.Record, of page: ExercisePage) -> some View {
        let formatter = model.weightFormatter
        let exercise = page.exercise
        let records = page.records
        switch record {
        case .heaviest, .leastHelp:
            if let best = records.best {
                tile(
                    record == .leastHelp ? "Least help" : "Heaviest set",
                    formatter.weightFirst(reps: best.reps, kilograms: best.weightKg, isIsometric: exercise.isIsometric),
                    note: record == .leastHelp ? nil : bodyWeightNote(best.weightKg, on: records.bestDate)
                )
            }
        case .estimatedMax:
            if let best = page.bestEstimatedMax {
                let value = "\(formatter.tenthsOrWhole(formatter.unit.fromKilograms(best))) \(formatter.unit.symbol)"
                tile("Estimated 1RM", value, spokenTitle: "Estimated one-rep max")
            }
        case .mostReps, .longestHold:
            if let most = records.mostReps {
                tile(record == .longestHold ? "Longest hold" : "Most reps",
                     formatter.summary(reps: most.reps, kilograms: exercise.weight(most.weightKg), isIsometric: exercise.isIsometric))
            }
        case .workouts:
            tile("Workouts", "\(records.workoutCount)")
        }
    }

    private func tile(_ title: String, _ value: String, note: String? = nil, spokenTitle: String? = nil) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            Text(title)
                .font(.footnote)
                .foregroundStyle(.inkSoft)
            Text(value)
                .font(.kitaeMono(17, relativeTo: .headline, bold: true))
                .foregroundStyle(.ink)
                .lineLimit(1)
                .minimumScaleFactor(0.6)
            if let note {
                Text(note)
                    .font(.footnote)
                    .foregroundStyle(.olive)
                    .lineLimit(1)
                    .minimumScaleFactor(0.8)
            }
        }
        .frame(maxWidth: .infinity, minHeight: 74, alignment: .leading)
        .padding(.horizontal, 16)
        .background(.card, in: .rect(cornerRadius: 22))
        .accessibilityElement(children: .combine)
        .accessibilityLabel([spokenTitle ?? title, value, note].compactMap { $0 }.joined(separator: ", "))
    }

    /// "1.25 × body weight": a weight against the body weight of the day it was lifted, once
    /// people have weighed in.
    private func bodyWeightNote(_ kilograms: Double, on day: Int?) -> String? {
        guard kilograms > 0, let day, let body = model.bodyLog.weightKg(on: day), body > 0 else { return nil }
        return "\(model.weightFormatter.number(kilograms / body)) × body weight"
    }

    /// Best by reps: the heaviest working set at each rep count done, three to a row, as
    /// Kitae for Android's page has it.
    private func repRecords(_ page: ExercisePage) -> some View {
        let formatter = model.weightFormatter
        return LazyVGrid(columns: Array(repeating: GridItem(.flexible(), spacing: 8, alignment: .leading), count: 3),
                         alignment: .leading, spacing: 12) {
            ForEach(page.records.byReps, id: \.reps) { set in
                VStack(alignment: .leading, spacing: 2) {
                    Text(counted(set.reps, "rep", "reps"))
                        .font(.footnote)
                        .foregroundStyle(.inkSoft)
                    Text("\(formatter.string(kilograms: set.weightKg)) \(formatter.unit.symbol)")
                        .font(.kitaeMono(15, relativeTo: .subheadline, bold: true))
                        .foregroundStyle(.ink)
                        .lineLimit(1)
                        .minimumScaleFactor(0.7)
                }
                .accessibilityElement(children: .combine)
            }
        }
    }

    // MARK: How to do it

    /// Its animation, then its steps, numbered.
    private func howTo(_ exercise: Exercise) -> some View {
        let steps = exercise.steps
        return VStack(alignment: .leading, spacing: 14) {
            if let motion = ExerciseMotions.motion(for: exercise) {
                ExerciseMotionView(motion: motion)
            }
            if steps.isEmpty {
                Text("No instructions yet. You can write your own with Edit.")
                    .font(.callout)
                    .foregroundStyle(.inkSoft)
            }
            ForEach(Array(steps.enumerated()), id: \.offset) { index, step in
                HStack(alignment: .top, spacing: 12) {
                    Text("\(index + 1)")
                        .font(.kitaeMono(13, relativeTo: .footnote, bold: true))
                        .foregroundStyle(.onOliveSoft)
                        .frame(width: 26, height: 26)
                        .background(.oliveSoft, in: .circle)
                        .accessibilityHidden(true)
                    Text(step)
                        .font(.callout)
                        .foregroundStyle(.ink)
                        .fixedSize(horizontal: false, vertical: true)
                        .padding(.top, 2)
                }
                .accessibilityElement(children: .combine)
                .accessibilityLabel("Step \(index + 1): \(step)")
            }
        }
    }

    // MARK: Workouts

    /// The latest three workouts with their sets, each opening its page, and Show more for up
    /// to ten.
    private func recent(_ page: ExercisePage) -> some View {
        let sessions = Array(page.history.prefix(showsMoreRecent ? Self.moreRecentCount : Self.recentCount))
        return VStack(spacing: 0) {
            ForEach(Array(sessions.enumerated()), id: \.element.id) { index, session in
                if index > 0 {
                    Hairline()
                }
                NavigationLink(value: AppRoute.workout(session.id)) {
                    HStack(spacing: 10) {
                        VStack(alignment: .leading, spacing: 2) {
                            Text(sessionTitle(session))
                                .font(.body.weight(.semibold))
                                .foregroundStyle(.ink)
                            Text(sessionSets(session, of: page.exercise))
                                .font(.kitaeMono(12, relativeTo: .caption))
                                .foregroundStyle(.inkSoft)
                                .lineLimit(2)
                                .multilineTextAlignment(.leading)
                        }
                        Spacer(minLength: 8)
                        Image(systemName: "chevron.forward")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.inkFaint)
                    }
                    .padding(.vertical, 10)
                    .frame(minHeight: 60)
                    .contentShape(.rect)
                }
                .buttonStyle(.plain)
            }
            if !showsMoreRecent, page.history.count > Self.recentCount {
                Hairline()
                Button("Show more") {
                    withAnimation(.snappy) { showsMoreRecent = true }
                }
                .font(.body.weight(.semibold))
                .foregroundStyle(.olive)
                .frame(maxWidth: .infinity, minHeight: 48, alignment: .leading)
                .contentShape(.rect)
            }
        }
    }

    /// "Wed, Oct 7 · Push A".
    private func sessionTitle(_ session: ExerciseSession) -> String {
        let date = HistoryDates.short(session.date, today: EpochDay.of(.now))
        guard let day = session.dayName else { return date }
        return "\(date) · \(day)"
    }

    /// "10 × 22.5 kg, 9 × 22.5 kg".
    private func sessionSets(_ session: ExerciseSession, of exercise: Exercise) -> String {
        session.sets
            .map { model.weightFormatter.summary(reps: $0.reps, kilograms: exercise.weight($0.weightKg), isIsometric: exercise.isIsometric) }
            .joined(separator: ", ")
    }

    private func load() {
        let id = id
        do {
            page = try model.database.read { db -> ExercisePage? in
                guard let exercise = try Exercises.exercise(db, id: id) else { return nil }
                return ExercisePage(exercise: exercise, history: try Exercises.history(db, exerciseID: id), today: EpochDay.of(.now))
            }
        } catch {
            model.problem = "Couldn't read the exercise. \(error.localizedDescription)"
        }
        hasLoaded = true
    }
}

/// The line of an exercise's progress, with the area under it and a dot for each workout. The
/// Body page draws weigh-ins with it too, placed by their days.
struct ProgressChart: View {
    /// Oldest first, in the unit people see.
    let values: [Double]
    /// The smallest step between the axis's lines, 1 for reps and seconds.
    let minimumStep: Double
    /// Where each value sits along the line, like its day. Evenly spaced without them.
    var positions: [Double]?
    let label: (Double) -> String

    var body: some View {
        let scale = ChartScale(values: values, minimumStep: minimumStep)
        let xs = positions ?? values.indices.map(Double.init)
        let start = xs.first ?? 0
        Chart {
            ForEach(Array(values.enumerated()), id: \.offset) { index, value in
                AreaMark(
                    x: .value("Workout", xs[index]),
                    yStart: .value("Bottom", scale.lower),
                    yEnd: .value("Value", value)
                )
                .foregroundStyle(Color.olive.opacity(0.12))
                LineMark(x: .value("Workout", xs[index]), y: .value("Value", value))
                    .foregroundStyle(Color.olive)
                    .lineStyle(StrokeStyle(lineWidth: 2.5, lineCap: .round, lineJoin: .round))
                PointMark(x: .value("Workout", xs[index]), y: .value("Value", value))
                    .symbol {
                        if index == values.count - 1 {
                            Circle()
                                .fill(Color.olive)
                                .frame(width: 10, height: 10)
                        } else {
                            Circle()
                                .fill(Color.card)
                                .overlay(Circle().stroke(Color.olive, lineWidth: 2))
                                .frame(width: 7, height: 7)
                        }
                    }
            }
        }
        .chartXScale(domain: start...max(xs.last ?? start, start + 1))
        .chartXAxis(.hidden)
        .chartYScale(domain: scale.lower...scale.upper)
        .chartYAxis {
            AxisMarks(position: .leading, values: scale.ticks) { value in
                AxisGridLine()
                    .foregroundStyle(Color.rule)
                AxisValueLabel {
                    if let number = value.as(Double.self) {
                        Text(label(number))
                            .font(.kitaeMono(10, relativeTo: .caption2))
                            .foregroundStyle(.inkSoft)
                    }
                }
            }
        }
    }
}

/// Round numbers for a chart's axis: at most three steps of 1, 2, 2.5 or 5 times a power of
/// ten, so 15 to 22.5 kg has lines at 15, 17.5, 20 and 22.5, as in the design. A flat line sits
/// in the middle.
nonisolated struct ChartScale: Hashable, Sendable {
    var lower: Double
    var upper: Double
    var step: Double

    init(values: [Double], minimumStep: Double = 0) {
        let low = values.min() ?? 0
        let high = values.max() ?? 0
        var range = high - low
        if range < 0.001 {
            range = max(abs(high) / 2, 1)
        }
        let magnitude = pow(10, floor(log10(range / 3)))
        let candidates: [Double] = [1, 2, 2.5, 5, 10]
        let step = max(candidates.map { $0 * magnitude }.first { range / $0 <= 3 } ?? magnitude * 10, minimumStep)
        self.step = step
        var lower = (low / step).rounded(.down) * step
        var upper = (high / step).rounded(.up) * step
        if upper - lower < step {
            lower -= step
            upper += step
        }
        self.lower = low >= 0 ? max(lower, 0) : lower
        self.upper = upper
    }

    var ticks: [Double] {
        Array(stride(from: lower, through: upper + step / 2, by: step))
    }
}
