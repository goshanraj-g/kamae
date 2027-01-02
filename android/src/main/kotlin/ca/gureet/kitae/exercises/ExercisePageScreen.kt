// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.exercises

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.clearAndSetSemantics
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.gureet.kitae.R
import ca.gureet.kitae.app.ExerciseDetails
import ca.gureet.kitae.app.ExerciseFold
import ca.gureet.kitae.app.HeadlineRecord
import ca.gureet.kitae.app.Library
import ca.gureet.kitae.app.Route
import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.ExerciseDraft
import ca.gureet.kitae.database.ExerciseProgress
import ca.gureet.kitae.database.ExerciseSession
import ca.gureet.kitae.model.BodyLog
import ca.gureet.kitae.model.WeightFormatter
import ca.gureet.kitae.model.restLabel
import ca.gureet.kitae.motion.ExerciseMotionCard
import ca.gureet.kitae.muscles.MuscleSummary
import ca.gureet.kitae.settings.ChoiceBar
import ca.gureet.kitae.ui.Dates
import ca.gureet.kitae.ui.components.DisplayText
import ca.gureet.kitae.ui.components.EmptyState
import ca.gureet.kitae.ui.components.Hairline
import ca.gureet.kitae.ui.components.KamaeIcon
import ca.gureet.kitae.ui.components.PageTopBar
import ca.gureet.kitae.ui.muscleName
import ca.gureet.kitae.ui.setSummary
import ca.gureet.kitae.ui.theme.KitaeType
import ca.gureet.kitae.ui.theme.kitaeColors
import ca.gureet.kitae.ui.weightFirst
import kotlin.math.abs
import kotlin.math.roundToInt

/** How many of the exercise's workouts its page lists, at first and after Show more. */
private const val RECENT_COUNT = 3
private const val MORE_RECENT_COUNT = 10

/**
 * An exercise's page (the iPhone's `ExerciseDetailView`): its name, muscle group and the muscles
 * it works, how its heaviest set or estimated one-rep max has gone over a range of time, and its
 * two best records, then rows that open to its best at each rep count, how to do it, and the
 * workouts it was in. The bar's menu has Edit, the note and the reference link.
 */
@Composable
fun ExercisePageScreen(
    details: ExerciseDetails?,
    loaded: Boolean,
    formatter: WeightFormatter,
    defaultRestSeconds: Int,
    today: Long,
    canDelete: Boolean,
    onOpen: (Route) -> Unit,
    onBack: () -> Unit,
    onSave: suspend (ExerciseDraft, Long) -> Long,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
    library: Library? = null,
    note: String? = null,
    onSaveNote: (String) -> Unit = {},
    figureAt: Double? = null,
    bodyLog: BodyLog = BodyLog(),
) {
    val colors = kitaeColors
    var isEditing by remember { mutableStateOf(false) }
    var isWritingNote by remember { mutableStateOf(false) }
    // What the chart follows, and how far back; null opens on the page's own range.
    var metric by rememberSaveable { mutableStateOf(ExerciseProgress.Metric.Best) }
    var range by rememberSaveable { mutableStateOf<ExerciseProgress.Range?>(null) }
    // The rows opened or closed while the page is open; null is as the page opens them.
    var bestByRepsOpen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var howToOpen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var recentOpen by rememberSaveable { mutableStateOf<Boolean?>(null) }
    var showsMoreRecent by rememberSaveable { mutableStateOf(false) }
    Column(modifier.fillMaxSize()) {
        PageTopBar(onBack) {
            if (details != null) {
                PageMenu(
                    details.exercise,
                    hasNote = note != null,
                    onEdit = { isEditing = true },
                    onNote = { isWritingNote = true },
                )
            }
        }
        if (details == null) {
            if (loaded) {
                Box(Modifier.fillMaxSize().padding(bottom = 64.dp), contentAlignment = Alignment.Center) {
                    EmptyState(R.drawable.ic_exercises, stringResource(R.string.exercise_gone), "")
                }
            }
            return@Column
        }
        val exercise = details.exercise
        val progress = details.progress
        Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(bottom = 24.dp)) {
            Header(details, library, defaultRestSeconds, note, onNote = { isWritingNote = true })
            if (details.history.isEmpty()) {
                Text(
                    stringResource(R.string.progress_after_first_workout),
                    Modifier.padding(start = 24.dp, end = 24.dp, top = 20.dp),
                    color = colors.inkSoft,
                    fontSize = 16.sp,
                    lineHeight = 22.sp,
                )
            } else {
                if (progress.points.size > 1) {
                    val opening = remember(details, today) { ExerciseProgress.openingRange(details.history, today) }
                    val shown = range ?: opening
                    val chart = remember(details, metric, shown, today) { details.chart(metric, shown, today) }
                    ProgressCard(
                        chart,
                        shown,
                        formatter,
                        today,
                        onMetric = { metric = it },
                        onRange = { range = it },
                        modifier = Modifier.padding(start = 16.dp, end = 16.dp, top = 20.dp),
                    )
                }
                RecordTiles(details, formatter, bodyLog, Modifier.padding(start = 16.dp, end = 16.dp, top = if (progress.points.size > 1) 12.dp else 20.dp))
            }
            Column(Modifier.padding(top = 20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                if (details.showsRepRecords) {
                    val open = bestByRepsOpen ?: details.opensFolded(ExerciseFold.BestByReps)
                    val isHelp = progress.measure == ExerciseProgress.Measure.Help
                    FoldRow(stringResource(if (isHelp) R.string.least_help_by_reps else R.string.best_by_reps), open, onToggle = { bestByRepsOpen = !open }) {
                        RepRecords(details, formatter)
                    }
                }
                val howTo = howToOpen ?: details.opensFolded(ExerciseFold.HowTo)
                FoldRow(stringResource(R.string.how_to), howTo, onToggle = { howToOpen = !howTo }) {
                    HowTo(exercise, library, figureAt)
                }
                if (details.history.isNotEmpty()) {
                    val open = recentOpen ?: details.opensFolded(ExerciseFold.Recent)
                    FoldRow(stringResource(R.string.recent_workouts), open, onToggle = { recentOpen = !open }) {
                        Recent(details, formatter, today, showsMoreRecent, onShowMore = { showsMoreRecent = true }, onOpen)
                    }
                }
            }
        }
    }
    if (isWritingNote && details != null) {
        ExerciseNoteSheet(details.exercise.name, note, onSave = onSaveNote, onDismiss = { isWritingNote = false })
    }
    if (isEditing && details != null) {
        ExerciseEditorSheet(
            exercise = details.exercise,
            start = ExerciseDraft(details.exercise),
            defaultRestSeconds = defaultRestSeconds,
            canDelete = canDelete,
            onSave = { draft -> onSave(draft, details.exercise.id) },
            onSaved = {},
            onDelete = {
                onDelete(details.exercise.id)
                onBack()
            },
            onDismiss = { isEditing = false },
        )
    }
}

/** The bar's menu: Edit, writing or changing the note, and See it done for the reference link. */
@Composable
private fun PageMenu(exercise: Exercise, hasNote: Boolean, onEdit: () -> Unit, onNote: () -> Unit) {
    val colors = kitaeColors
    val uriHandler = LocalUriHandler.current
    var open by remember { mutableStateOf(false) }
    Box {
        IconButton(onClick = { open = true }) { KamaeIcon(R.drawable.ic_more, stringResource(R.string.options)) }
        DropdownMenu(expanded = open, onDismissRequest = { open = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.edit), color = colors.ink) },
                leadingIcon = { KamaeIcon(R.drawable.ic_edit, null, tint = colors.ink) },
                onClick = {
                    open = false
                    onEdit()
                },
            )
            DropdownMenuItem(
                text = { Text(stringResource(if (hasNote) R.string.change_note else R.string.add_note), color = colors.ink) },
                leadingIcon = { KamaeIcon(if (hasNote) R.drawable.ic_note else R.drawable.ic_add_note, null, tint = colors.ink) },
                onClick = {
                    open = false
                    onNote()
                },
            )
            exercise.referenceLink?.let { link ->
                DropdownMenuItem(
                    text = { Text(stringResource(R.string.see_it_done), color = colors.ink) },
                    leadingIcon = { KamaeIcon(R.drawable.ic_start, null, tint = colors.ink) },
                    onClick = {
                        open = false
                        uriHandler.openUri(link)
                    },
                )
            }
        }
    }
}

/** The name, its muscle group and rest, the muscles it works, and its note when it has one. */
@Composable
private fun Header(details: ExerciseDetails, library: Library?, defaultRestSeconds: Int, note: String?, onNote: () -> Unit) {
    val colors = kitaeColors
    val exercise = details.exercise
    Column(Modifier.padding(horizontal = 22.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        DisplayText(
            exercise.name,
            KitaeType.exerciseTitle.copy(lineHeight = 56.sp),
            colors.olive,
            Modifier.padding(top = 6.dp).semantics { heading() },
            minSize = 30.sp,
            maxLines = 3,
        )
        val rest = exercise.restSeconds ?: defaultRestSeconds
        val group = listOfNotNull(
            muscleName(exercise.muscle).takeIf { exercise.muscle != null } ?: exercise.target,
            stringResource(R.string.rest_chip, if (rest > 0) restLabel(rest) else stringResource(R.string.rest_off)),
            stringResource(R.string.held).takeIf { exercise.isIsometric },
        ).joinToString(" · ")
        Text(group, Modifier.padding(start = 2.dp), color = colors.inkSoft, style = KitaeType.smallCaption)
        if (library != null) {
            library.muscles.work(exercise)?.let { work ->
                MuscleSummary(library.muscles.map, work, Modifier.padding(start = 2.dp))
            }
        }
        if (note != null) NoteRow(note, onClick = onNote)
    }
}

/**
 * A card with [title] that opens to show [content] when it's tapped, and closes again. TalkBack
 * reads it as a button that's open or closed.
 */
@Composable
private fun FoldRow(title: String, open: Boolean, onToggle: () -> Unit, content: @Composable () -> Unit) {
    val colors = kitaeColors
    val state = stringResource(if (open) R.string.fold_open else R.string.fold_closed)
    val action = stringResource(if (open) R.string.fold_close else R.string.fold_open_action)
    Column(Modifier.padding(horizontal = 16.dp).fillMaxWidth().background(colors.card, RoundedCornerShape(22.dp))) {
        Row(
            Modifier
                .fillMaxWidth()
                .clip(RoundedCornerShape(22.dp))
                .clickable(onClickLabel = action, role = Role.Button, onClick = onToggle)
                .semantics { stateDescription = state }
                .heightIn(min = 56.dp)
                .padding(horizontal = 16.dp),
            horizontalArrangement = Arrangement.spacedBy(10.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(title, Modifier.weight(1f), color = colors.ink, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
            KamaeIcon(R.drawable.ic_chevron_down, null, Modifier.rotate(if (open) 180f else 0f), tint = colors.inkFaint, size = 20.dp)
        }
        if (open) {
            Box(Modifier.fillMaxWidth().padding(start = 16.dp, end = 16.dp, bottom = 16.dp)) { content() }
        }
    }
}

/** The measure's name in a caption: ".heaviest set", or ".estimated 1RM". */
@Composable
private fun measureCaption(progress: ExerciseProgress): String = stringResource(
    when (progress.measure) {
        ExerciseProgress.Measure.Weight ->
            if (progress.metric == ExerciseProgress.Metric.EstimatedMax) R.string.caption_estimated_max else R.string.caption_heaviest_set
        ExerciseProgress.Measure.Help -> R.string.caption_least_help
        ExerciseProgress.Measure.Reps -> R.string.caption_most_reps
        ExerciseProgress.Measure.Seconds -> R.string.caption_longest_hold
    },
)

@Composable
private fun measureName(progress: ExerciseProgress): String = stringResource(
    when (progress.measure) {
        ExerciseProgress.Measure.Weight ->
            if (progress.metric == ExerciseProgress.Metric.EstimatedMax) R.string.measure_estimated_max else R.string.measure_heaviest_set
        ExerciseProgress.Measure.Help -> R.string.measure_least_help
        ExerciseProgress.Measure.Reps -> R.string.measure_most_reps
        ExerciseProgress.Measure.Seconds -> R.string.measure_longest_hold
    },
)

/** A value in the unit people see: pounds when Settings says so. */
private fun display(value: Double, measure: ExerciseProgress.Measure, formatter: WeightFormatter) =
    if (measure.isWeight) formatter.unit.fromKilograms(value) else value

private fun axisLabel(value: Double, progress: ExerciseProgress, formatter: WeightFormatter): String = when {
    progress.measure == ExerciseProgress.Measure.Seconds -> "${value.roundToInt()}s"
    value == value.roundToInt().toDouble() -> "${value.roundToInt()}"
    // An estimate is only good to a tenth.
    progress.metric == ExerciseProgress.Metric.EstimatedMax -> formatter.tenthsOrWhole(value)
    else -> formatter.number(value)
}

/** "August", or "Oct 3" when the chart starts in the month it ends. */
private fun sinceLabel(first: Long, last: Long, today: Long): String {
    val start = java.time.LocalDate.ofEpochDay(first)
    val end = java.time.LocalDate.ofEpochDay(last)
    if (start.year == end.year && start.monthValue == end.monthValue) return Dates.dayAndMonth(first)
    return Dates.monthTitle(start.year, start.monthValue, today)
}

/** "+7.5 kg since August", or on an assisted machine "5 kg less help since August". */
@Composable
private fun changeLabel(progress: ExerciseProgress, formatter: WeightFormatter, today: Long): String {
    if (progress.points.size < 2) return ""
    val first = progress.points.first()
    val last = progress.points.last()
    val since = sinceLabel(first.date, last.date, today)
    val change = display(progress.change, progress.measure, formatter)
    if (abs(change) < 0.01) return stringResource(R.string.no_change_since, since)
    val amount = when (progress.measure) {
        ExerciseProgress.Measure.Weight, ExerciseProgress.Measure.Help -> {
            val number = if (progress.metric == ExerciseProgress.Metric.EstimatedMax) formatter.tenthsOrWhole(abs(change)) else formatter.number(abs(change))
            "$number ${formatter.unit.symbol}"
        }
        ExerciseProgress.Measure.Reps -> abs(change).roundToInt().let { pluralStringResource(R.plurals.reps, it, it) }
        ExerciseProgress.Measure.Seconds -> "${abs(change).roundToInt()}s"
    }
    if (progress.measure == ExerciseProgress.Measure.Help) {
        return stringResource(if (change < 0) R.string.less_help_since else R.string.more_help_since, amount, since)
    }
    return stringResource(R.string.change_since, (if (change > 0) "+" else "−") + amount, since)
}

/**
 * The card with the line of [progress], as the canvas draws it, placed by the workouts' days: a
 * switch between the heaviest set and the estimated one-rep max where it's offered, and the
 * [range] of time under it.
 */
@Composable
private fun ProgressCard(
    progress: ExerciseProgress,
    range: ExerciseProgress.Range,
    formatter: WeightFormatter,
    today: Long,
    onMetric: (ExerciseProgress.Metric) -> Unit,
    onRange: (ExerciseProgress.Range) -> Unit,
    modifier: Modifier = Modifier,
) {
    val colors = kitaeColors
    val values = progress.points.map { display(it.value, progress.measure, formatter) }
    val unit = if (progress.measure.isWeight) " ${formatter.unit.symbol}" else ""
    Column(
        modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(24.dp)).padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Row(verticalAlignment = Alignment.Bottom) {
            Text(measureCaption(progress), Modifier.weight(1f).alignByBaseline(), color = colors.inkSoft, style = KitaeType.sectionCaption)
            Text(changeLabel(progress, formatter, today), Modifier.alignByBaseline(), color = colors.olive, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        }
        if (progress.metrics.size > 1) {
            val names = mapOf(
                ExerciseProgress.Metric.Best to stringResource(R.string.tile_heaviest_set),
                ExerciseProgress.Metric.EstimatedMax to stringResource(R.string.metric_estimated_max),
            )
            ChoiceBar(progress.metrics.map { it to names.getValue(it) }, progress.metric, onSelect = onMetric)
        }
        if (progress.points.size > 1) {
            val first = progress.points.first()
            val last = progress.points.last()
            val description = stringResource(
                R.string.chart_description,
                measureName(progress),
                axisLabel(values.first(), progress, formatter) + unit,
                Dates.dayAndMonth(first.date),
                axisLabel(values.last(), progress, formatter) + unit,
                Dates.dayAndMonth(last.date),
            )
            Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                ProgressChart(
                    values,
                    minimumStep = if (progress.measure.isWeight) 0.5 else 1.0,
                    label = { axisLabel(it, progress, formatter) },
                    modifier = Modifier.fillMaxWidth().height(132.dp).clearAndSetSemantics { contentDescription = description },
                    // Placed by their days, so a gap in training shows as one.
                    positions = progress.points.map { it.date.toDouble() },
                )
                Row(Modifier.clearAndSetSemantics {}) {
                    Text(Dates.dayAndMonth(first.date), Modifier.weight(1f), color = colors.inkSoft, style = KitaeType.fieldCaption)
                    Text(Dates.dayAndMonth(last.date), color = colors.inkSoft, style = KitaeType.fieldCaption)
                }
            }
        } else {
            Box(Modifier.fillMaxWidth().height(132.dp), contentAlignment = Alignment.Center) {
                Text(stringResource(R.string.too_few_in_range), color = colors.inkSoft, fontSize = 16.sp)
            }
        }
        val ranges = listOf(
            ExerciseProgress.Range.OneMonth to stringResource(R.string.range_one_month),
            ExerciseProgress.Range.ThreeMonths to stringResource(R.string.range_three_months),
            ExerciseProgress.Range.SixMonths to stringResource(R.string.range_six_months),
            ExerciseProgress.Range.OneYear to stringResource(R.string.range_one_year),
            ExerciseProgress.Range.All to stringResource(R.string.range_all),
        )
        ChoiceBar(ranges, range, onSelect = onRange)
    }
}

/** The records that matter most for the exercise, side by side (the iPhone's `recordTiles`). */
@Composable
private fun RecordTiles(details: ExerciseDetails, formatter: WeightFormatter, bodyLog: BodyLog, modifier: Modifier = Modifier) {
    val exercise = details.exercise
    val records = details.records
    val isIsometric = exercise.isIsometric
    Row(modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        for (record in details.headlineRecords) {
            when (record) {
                HeadlineRecord.Heaviest, HeadlineRecord.LeastHelp -> records.best?.let { best ->
                    val isHelp = record == HeadlineRecord.LeastHelp
                    // "1.25 × body weight", against the weight of the day it was lifted, once people weigh in.
                    val body = records.bestDate?.let(bodyLog::weightKg)?.takeIf { !isHelp && best.weightKg > 0 && it > 0 }
                    Tile(
                        stringResource(if (isHelp) R.string.tile_least_help else R.string.tile_heaviest_set),
                        weightFirst(formatter, best.reps, best.weightKg, isIsometric),
                        Modifier.weight(1f),
                        note = body?.let { stringResource(R.string.body_weight_ratio, formatter.number(best.weightKg / it)) },
                    )
                }
                HeadlineRecord.EstimatedMax -> details.bestEstimatedMax?.let { best ->
                    Tile(
                        stringResource(R.string.tile_estimated_max),
                        "${formatter.tenthsOrWhole(formatter.unit.fromKilograms(best))} ${formatter.unit.symbol}",
                        Modifier.weight(1f),
                        spokenTitle = stringResource(R.string.spoken_estimated_max),
                    )
                }
                HeadlineRecord.MostReps, HeadlineRecord.LongestHold -> records.mostReps?.let { most ->
                    Tile(
                        stringResource(if (record == HeadlineRecord.LongestHold) R.string.tile_longest_hold else R.string.tile_most_reps),
                        setSummary(formatter, most.reps, exercise.weight(most.weightKg), isIsometric),
                        Modifier.weight(1f),
                    )
                }
                HeadlineRecord.Workouts -> Tile(stringResource(R.string.tile_workouts), "${records.workoutCount}", Modifier.weight(1f))
            }
        }
    }
}

/** Best by reps: the heaviest working set at each rep count done, three to a row (the iPhone's `repRecords`). */
@Composable
private fun RepRecords(details: ExerciseDetails, formatter: WeightFormatter) {
    val colors = kitaeColors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        for (row in details.records.byReps.chunked(3)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                for (set in row) {
                    Column(Modifier.weight(1f).semantics(mergeDescendants = true) {}, verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(pluralStringResource(R.plurals.reps, set.reps, set.reps), color = colors.inkSoft, fontSize = 13.sp, lineHeight = 18.sp)
                        Text(
                            "${formatter.string(set.weightKg)} ${formatter.unit.symbol}",
                            color = colors.ink,
                            style = KitaeType.step.copy(fontWeight = FontWeight.Bold),
                            maxLines = 1,
                        )
                    }
                }
                // Short rows keep their cells in the same columns as the rows above.
                repeat(3 - row.size) { Box(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
private fun Tile(title: String, value: String, modifier: Modifier = Modifier, note: String? = null, spokenTitle: String? = null) {
    val colors = kitaeColors
    val spoken = listOfNotNull(spokenTitle ?: title, value, note).joinToString(", ")
    Column(
        modifier
            .heightIn(min = 96.dp)
            .background(colors.card, RoundedCornerShape(22.dp))
            .padding(start = 14.dp, end = 14.dp, top = 14.dp, bottom = 12.dp)
            .clearAndSetSemantics { contentDescription = spoken },
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(title, color = colors.ink, fontSize = 15.sp, lineHeight = 20.sp, fontWeight = FontWeight.Medium)
        Text(value, color = colors.ink, style = KitaeType.step.copy(fontSize = 19.sp, lineHeight = 26.sp, fontWeight = FontWeight.Bold), maxLines = 1)
        if (note != null) Text(note, color = colors.olive, fontSize = 13.sp, lineHeight = 18.sp, maxLines = 1)
    }
}

/** How to: the animation, then the steps, numbered. */
@Composable
private fun HowTo(exercise: Exercise, library: Library?, figureAt: Double?) {
    val colors = kitaeColors
    val steps = exercise.steps
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        if (library != null) {
            val motion = remember(exercise.libraryKey, library) { library.motions.motion(exercise) }
            if (motion != null) {
                val figure = remember(motion, library) { motion.muscles(library.muscles) }
                ExerciseMotionCard(motion, figure, at = figureAt)
            }
        }
        if (steps.isEmpty()) Text(stringResource(R.string.no_instructions), color = colors.inkSoft, fontSize = 16.sp)
        steps.forEachIndexed { index, step ->
            val label = stringResource(R.string.step_label, index + 1, step)
            Row(Modifier.clearAndSetSemantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.size(26.dp).background(colors.oliveSoft, CircleShape), contentAlignment = Alignment.Center) {
                    Text("${index + 1}", color = colors.onOliveSoft, style = KitaeType.smallCaption.copy(fontWeight = FontWeight.Bold))
                }
                Text(step, Modifier.padding(top = 2.dp), color = colors.ink, fontSize = 16.sp, lineHeight = 22.sp)
            }
        }
    }
}

/** Recent workouts: the latest three with their sets, each opening its page, and Show more for up to ten. */
@Composable
private fun Recent(
    details: ExerciseDetails,
    formatter: WeightFormatter,
    today: Long,
    showsMore: Boolean,
    onShowMore: () -> Unit,
    onOpen: (Route) -> Unit,
) {
    val colors = kitaeColors
    val sessions = details.history.take(if (showsMore) MORE_RECENT_COUNT else RECENT_COUNT)
    Column(Modifier.fillMaxWidth()) {
        sessions.forEachIndexed { index, session ->
            if (index > 0) Hairline(start = 0.dp)
            RecentRow(session, details, formatter, today, onClick = { onOpen(Route.PastWorkout(session.id)) })
        }
        if (!showsMore && details.history.size > RECENT_COUNT) {
            Hairline(start = 0.dp)
            Text(
                stringResource(R.string.show_more),
                Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onShowMore).heightIn(min = 48.dp).padding(vertical = 13.dp),
                color = colors.olive,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
    }
}

@Composable
private fun RecentRow(session: ExerciseSession, details: ExerciseDetails, formatter: WeightFormatter, today: Long, onClick: () -> Unit) {
    val colors = kitaeColors
    val exercise = details.exercise
    val date = Dates.short(session.date, today)
    Row(
        Modifier.fillMaxWidth().clickable(role = Role.Button, onClick = onClick).heightIn(min = 60.dp).padding(vertical = 10.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(session.dayName?.let { "$date · $it" } ?: date, color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
            Text(
                session.sets.map { setSummary(formatter, it.reps, exercise.weight(it.weightKg), exercise.isIsometric) }.joinToString(", "),
                color = colors.inkSoft,
                style = KitaeType.sectionCaption,
                maxLines = 2,
            )
        }
        KamaeIcon(R.drawable.ic_chevron_forward, null, tint = colors.inkFaint, size = 20.dp)
    }
}
