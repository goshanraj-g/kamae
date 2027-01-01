// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.history

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.gureet.kitae.R
import ca.gureet.kitae.app.Route
import ca.gureet.kitae.app.WorkoutRecord
import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.SetDraft
import ca.gureet.kitae.database.SetType
import ca.gureet.kitae.database.WorkoutExercise
import ca.gureet.kitae.database.WorkoutSet
import ca.gureet.kitae.database.setNames
import ca.gureet.kitae.model.BodyLog
import ca.gureet.kitae.model.WeightFormatter
import ca.gureet.kitae.model.activeKilocalories
import ca.gureet.kitae.model.doneSets
import ca.gureet.kitae.ui.Dates
import ca.gureet.kitae.ui.components.BarTextButton
import ca.gureet.kitae.ui.components.Caption
import ca.gureet.kitae.ui.components.ConfirmDialog
import ca.gureet.kitae.ui.components.DisplayText
import ca.gureet.kitae.ui.components.EmptyState
import ca.gureet.kitae.ui.components.Hairline
import ca.gureet.kitae.ui.components.KamaeIcon
import ca.gureet.kitae.ui.components.PageTopBar
import ca.gureet.kitae.ui.components.Swipeable
import ca.gureet.kitae.ui.muscleName
import ca.gureet.kitae.ui.setSummary
import ca.gureet.kitae.ui.theme.KitaeType
import ca.gureet.kitae.ui.theme.kitaeColors
import ca.gureet.kitae.ui.workoutDetails
import ca.gureet.kitae.ui.workoutTitle
import ca.gureet.kitae.workout.FieldKey
import ca.gureet.kitae.workout.KeyboardBar
import ca.gureet.kitae.workout.SetOptionsSheet
import ca.gureet.kitae.workout.SetRow
import ca.gureet.kitae.workout.draft
import kotlinx.coroutines.launch

/**
 * Fixing a finished workout from its page (the iPhone's `PastWorkoutEditor`). Each change is saved
 * straight away and starts no rest: the workout is over, and the rest of the one in progress, if
 * any, is left as it is.
 */
interface PastWorkoutActions {
    /** Changes a set's reps, weight, type or rest. */
    fun updatePastSet(setId: Long, draft: SetDraft)

    fun setPastSetDone(setId: Long, isDone: Boolean)

    /** Adds a done set like the exercise's last one in the workout, and returns its id. */
    suspend fun addPastSet(workoutId: Long, exerciseId: Long, dayId: Long?): Long

    fun deletePastSet(setId: Long)

    /** Ends editing, after which everything is read again; [hasChanges] says whether anything changed. */
    suspend fun endEditing(workoutId: Long, hasChanges: Boolean): EditEnding

    /**
     * Takes the corrected sets into the day's plan, with [addedSetIds], the sets added while
     * editing, joining it. The shared module changes nothing unless it's the latest workout of its day.
     */
    fun updatePlanFrom(workoutId: Long, addedSetIds: List<Long>)
}

/** What ending an edit leads to (the iPhone's `PastWorkoutEditor.Ending`). */
enum class EditEnding {
    /** Nothing more to ask. */
    Done,

    /** Every set was deleted, so the workout was too, as Finish removes an empty one. */
    Deleted,

    /** The workout was changed and is the latest of its day: the day's plan can take its sets. */
    OffersPlan,
}

/**
 * A past workout as it was saved (the iPhone's `WorkoutDetailView`): its name, date and length,
 * then each exercise's sets, with the ones not done marked ".skipped". At the top, the workout of
 * the same day before it, Edit, and a menu to edit the day or delete the workout.
 *
 * Edit fixes its sets in place (the iPhone's `PastWorkoutEditView`), with the workout's own set
 * rows, the steps above the keyboard and the set options, but no rest timer. Done, or going back,
 * ends editing, and asks once whether the day's plan takes the corrected sets when this is the
 * latest workout of its day. [actions] is null where it can't be edited, like the workout in progress.
 */
@Composable
fun PastWorkoutScreen(
    record: WorkoutRecord?,
    loaded: Boolean,
    formatter: WeightFormatter,
    today: Long,
    onOpen: (Route) -> Unit,
    onBack: () -> Unit,
    onDelete: (Long) -> Unit,
    modifier: Modifier = Modifier,
    bodyLog: BodyLog = BodyLog(),
    actions: PastWorkoutActions? = null,
    defaultRestSeconds: Int = 0,
) {
    val colors = kitaeColors
    val scope = rememberCoroutineScope()
    val focusManager = LocalFocusManager.current
    var menuOpen by remember { mutableStateOf(false) }
    var confirmsDelete by remember { mutableStateOf(false) }
    var editing by remember { mutableStateOf(false) }
    var hasChanges by remember { mutableStateOf(false) }
    val addedSetIds = remember { mutableStateListOf<Long>() }
    var focused by remember { mutableStateOf<FieldKey?>(null) }
    var optionsFor by remember { mutableStateOf<Long?>(null) }
    var offersPlan by remember { mutableStateOf(false) }
    val canEdit = actions != null && record != null && record.summary.workout.isFinished

    fun changed() {
        hasChanges = true
    }

    fun stopEditing() {
        editing = false
        hasChanges = false
        addedSetIds.clear()
        offersPlan = false
    }

    fun finishEditing() {
        val workoutId = record?.summary?.workout?.id ?: return
        val editActions = actions ?: return
        focusManager.clearFocus()
        scope.launch {
            when (editActions.endEditing(workoutId, hasChanges)) {
                EditEnding.Deleted -> {
                    stopEditing()
                    onBack()
                }
                EditEnding.OffersPlan -> offersPlan = true
                EditEnding.Done -> stopEditing()
            }
        }
    }

    BackHandler(enabled = editing && focused == null) { finishEditing() }
    Column(modifier.fillMaxSize()) {
        PageTopBar(if (editing) ::finishEditing else onBack) {
            if (record != null && editing) {
                BarTextButton(stringResource(R.string.done), ::finishEditing)
            } else if (record != null) {
                if (canEdit) BarTextButton(stringResource(R.string.edit), { editing = true })
                val title = workoutTitle(record.summary)
                record.previousId?.let { previous ->
                    IconButton(onClick = { onOpen(Route.PastWorkout(previous)) }) {
                        KamaeIcon(R.drawable.ic_history, stringResource(R.string.previous_workout, title))
                    }
                }
                Box {
                    IconButton(onClick = { menuOpen = true }) { KamaeIcon(R.drawable.ic_more, stringResource(R.string.more_options)) }
                    DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                        val planId = record.summary.workout.planId
                        val dayId = record.summary.workout.dayId
                        if (planId != null && dayId != null && record.summary.dayName != null) {
                            DropdownMenuItem(
                                text = { Text(stringResource(R.string.edit_named, title)) },
                                leadingIcon = { KamaeIcon(R.drawable.ic_edit, null) },
                                onClick = {
                                    menuOpen = false
                                    onOpen(Route.PlanEditor(planId, dayId))
                                },
                            )
                        }
                        DropdownMenuItem(
                            text = { Text(stringResource(R.string.delete_workout), color = colors.error) },
                            leadingIcon = { KamaeIcon(R.drawable.ic_delete, null, tint = colors.error) },
                            onClick = {
                                menuOpen = false
                                confirmsDelete = true
                            },
                        )
                    }
                }
            }
        }
        when {
            record != null && editing -> Box(
                Modifier
                    .fillMaxSize()
                    .pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } },
            ) {
                LazyColumn(
                    Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 96.dp),
                    verticalArrangement = Arrangement.spacedBy(20.dp),
                ) {
                    item(key = "header") {
                        Column(Modifier.padding(horizontal = 8.dp)) {
                            DisplayText(workoutTitle(record.summary), KitaeType.pageTitle, colors.ink, Modifier.semantics { heading() }, minSize = 24.sp, maxLines = 2)
                            Caption("${stringResource(R.string.caption_editing)} · ${Dates.long(record.summary.workout.date, today)}", Modifier.padding(top = 2.dp))
                        }
                    }
                    if (record.exercises.isEmpty()) {
                        item(key = "empty") {
                            Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Caption(stringResource(R.string.caption_no_sets))
                                Text(stringResource(R.string.no_sets_left_text), color = colors.inkSoft, fontSize = 15.sp)
                            }
                        }
                    }
                    items(record.exercises, key = { it.exercise.id }) { exercise ->
                        EditableExercise(
                            exercise,
                            formatter,
                            focused,
                            onFocus = { focused = it },
                            onOptions = { optionsFor = it },
                            onAdd = {
                                focusManager.clearFocus()
                                changed()
                                scope.launch {
                                    val workout = record.summary.workout
                                    actions?.addPastSet(workout.id, exercise.exercise.id, workout.dayId)?.let { addedSetIds += it }
                                }
                            },
                            onChange = { setId, draft ->
                                changed()
                                actions?.updatePastSet(setId, draft)
                            },
                            onToggleDone = { set ->
                                focusManager.clearFocus()
                                changed()
                                actions?.setPastSetDone(set.id, !set.isDone)
                            },
                            onDelete = { setId ->
                                focusManager.clearFocus()
                                changed()
                                addedSetIds -= setId
                                actions?.deletePastSet(setId)
                            },
                        )
                    }
                }
                focused?.let { field ->
                    KeyboardBar(
                        record.exercises,
                        field,
                        formatter,
                        onChange = { setId, draft ->
                            changed()
                            actions?.updatePastSet(setId, draft)
                        },
                        onDone = { focusManager.clearFocus() },
                    )
                }
            }
            record != null -> LazyColumn(
                Modifier.fillMaxSize(),
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, bottom = 24.dp),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                item(key = "header") { Header(record, today, bodyLog) }
                if (record.exercises.isEmpty()) {
                    item(key = "empty") {
                        Text(stringResource(R.string.no_sets_saved), Modifier.padding(horizontal = 8.dp), color = colors.inkSoft, fontSize = 15.sp)
                    }
                }
                items(record.exercises, key = { it.exercise.id }) { exercise ->
                    ExerciseCard(exercise, formatter, onOpen = { onOpen(Route.ExercisePage(exercise.exercise.id)) })
                }
            }
            loaded -> Box(Modifier.fillMaxSize().padding(bottom = 64.dp), contentAlignment = Alignment.Center) {
                EmptyState(R.drawable.ic_history, stringResource(R.string.workout_deleted), "")
            }
        }
    }
    val options = optionsFor?.let { id ->
        record?.exercises?.firstNotNullOfOrNull { exercise -> exercise.sets.firstOrNull { it.id == id }?.let { exercise to it } }
    }
    if (editing && options != null) {
        val (exercise, set) = options
        SetOptionsSheet(
            exercise,
            set,
            defaultRestSeconds,
            onType = { type ->
                changed()
                actions?.updatePastSet(set.id, set.draft().copy(type = type))
            },
            onRest = { seconds ->
                changed()
                actions?.updatePastSet(set.id, set.draft().copy(restSeconds = seconds))
            },
            onDelete = {
                optionsFor = null
                changed()
                addedSetIds -= set.id
                actions?.deletePastSet(set.id)
            },
            onDismiss = { optionsFor = null },
        )
    }
    if (offersPlan && record != null) {
        val day = workoutTitle(record.summary)
        val workoutId = record.summary.workout.id
        val added = addedSetIds.toList()
        ConfirmDialog(
            title = stringResource(R.string.update_day_question, day),
            text = stringResource(R.string.update_day_text, day),
            confirm = stringResource(R.string.update_day, day),
            // Either answer, or tapping away, ends editing; the confirm button then updates the day.
            onConfirm = { actions?.updatePlanFrom(workoutId, added) },
            onDismiss = ::stopEditing,
            destructive = false,
            dismiss = stringResource(R.string.only_this_workout),
        )
    }
    if (confirmsDelete && record != null) {
        ConfirmDialog(
            title = stringResource(R.string.delete_workout_question),
            text = stringResource(R.string.delete_workout_text),
            confirm = stringResource(R.string.delete_workout),
            onConfirm = {
                onDelete(record.summary.workout.id)
                onBack()
            },
            onDismiss = { confirmsDelete = false },
        )
    }
}

@Composable
private fun Header(record: WorkoutRecord, today: Long, bodyLog: BodyLog) {
    val colors = kitaeColors
    val summary = record.summary
    val kilocalories = bodyLog.activeKilocalories(summary, record.exercises.flatMap { it.doneSets })
    Column(Modifier.padding(horizontal = 8.dp).padding(bottom = 4.dp)) {
        DisplayText(
            workoutTitle(summary),
            KitaeType.pageTitle,
            if (summary.isSkipped) colors.inkSoft else colors.ink,
            Modifier.semantics { heading() },
            minSize = 24.sp,
            maxLines = 2,
        )
        Caption(Dates.long(summary.workout.date, today), Modifier.padding(top = 2.dp))
        Caption(if (summary.isSkipped) stringResource(R.string.skipped) else workoutDetails(summary, kilocalories))
    }
}

/** An exercise's sets on Card, its name opening its page. */
@Composable
private fun ExerciseCard(item: WorkoutExercise, formatter: WeightFormatter, onOpen: () -> Unit) {
    val colors = kitaeColors
    val names = setNames(item.sets.map { SetType.fromStored(it.type) })
    Column(Modifier.fillMaxWidth().background(colors.card, RoundedCornerShape(24.dp))) {
        ExerciseHeader(item.exercise, onOpen)
        item.sets.forEachIndexed { index, set ->
            Hairline(start = 44.dp)
            Row(
                Modifier.fillMaxWidth().heightIn(min = 44.dp).padding(start = 44.dp, end = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    SetType.fromStored(set.type).letter.orEmpty(),
                    Modifier.width(28.dp).semantics { contentDescription = names[index] },
                    color = colors.inkSoft,
                    style = KitaeType.step.copy(fontWeight = FontWeight.Bold),
                )
                Text(
                    setSummary(formatter, set.reps, item.exercise.weight(set.weightKg), item.exercise.isIsometric),
                    Modifier.weight(1f),
                    color = if (set.isDone) colors.ink else colors.inkSoft,
                    style = KitaeType.step,
                )
                if (!set.isDone) Text(stringResource(R.string.skipped), color = colors.inkSoft, style = KitaeType.sectionCaption)
            }
        }
    }
}

/**
 * An exercise's sets while its workout is being fixed, as the workout shows them (its
 * `ExerciseSection`): the name, + to add a done set, and each set's row, which swipes away to delete it.
 */
@Composable
private fun EditableExercise(
    exercise: WorkoutExercise,
    formatter: WeightFormatter,
    focused: FieldKey?,
    onFocus: (FieldKey?) -> Unit,
    onOptions: (Long) -> Unit,
    onAdd: () -> Unit,
    onChange: (Long, SetDraft) -> Unit,
    onToggleDone: (WorkoutSet) -> Unit,
    onDelete: (Long) -> Unit,
) {
    val colors = kitaeColors
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(
                exercise.exercise.name,
                Modifier.weight(1f).padding(start = 4.dp).semantics { heading() },
                color = colors.olive,
                style = KitaeType.sectionTitle,
            )
            val addLabel = stringResource(R.string.add_set_to, exercise.exercise.name)
            IconButton(onClick = onAdd, modifier = Modifier.size(48.dp)) {
                Box(Modifier.size(36.dp).background(colors.oliveSoft, CircleShape), contentAlignment = Alignment.Center) {
                    KamaeIcon(R.drawable.ic_add, addLabel, tint = colors.onOliveSoft, size = 20.dp)
                }
            }
        }
        val names = setNames(exercise.sets.map { SetType.fromStored(it.type) })
        exercise.sets.forEachIndexed { index, set ->
            key(set.id) {
                Swipeable(onSwiped = { onDelete(set.id) }, shape = RoundedCornerShape(18.dp), background = colors.paper) {
                    SetRow(
                        set,
                        names[index],
                        exercise.exercise,
                        formatter,
                        focused,
                        onFocus,
                        onOptions = { onOptions(set.id) },
                        onChange = { onChange(set.id, it) },
                        onToggleDone = { onToggleDone(set) },
                    )
                }
            }
        }
    }
}

/** An exercise's name and muscle, opening its page; shared with the plan editor's cards. */
@Composable
fun ExerciseHeader(exercise: Exercise, onOpen: (() -> Unit)?, modifier: Modifier = Modifier) {
    val colors = kitaeColors
    Row(
        modifier
            .fillMaxWidth()
            .then(if (onOpen != null) Modifier.clickable(onClickLabel = stringResource(R.string.shows_exercise), role = Role.Button, onClick = onOpen) else Modifier)
            .heightIn(min = 54.dp)
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Text(exercise.name, Modifier.weight(1f), color = colors.ink, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        Text(muscleName(exercise.muscle).takeIf { exercise.muscle != null } ?: exercise.target, color = colors.inkSoft, fontSize = 13.sp)
    }
}
