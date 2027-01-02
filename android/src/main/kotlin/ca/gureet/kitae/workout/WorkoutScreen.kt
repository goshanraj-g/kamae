// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.workout

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.IconButton
import androidx.compose.material3.Snackbar
import androidx.compose.material3.SnackbarDuration
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.SnackbarResult
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.rotate
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import ca.gureet.kitae.R
import ca.gureet.kitae.app.Library
import ca.gureet.kitae.app.Route
import ca.gureet.kitae.app.WorkoutState
import ca.gureet.kitae.database.EpochDay
import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.ExerciseSession
import ca.gureet.kitae.database.FinishMode
import ca.gureet.kitae.database.SetDraft
import ca.gureet.kitae.database.SetType
import ca.gureet.kitae.database.WorkoutExercise
import ca.gureet.kitae.database.WorkoutSet
import ca.gureet.kitae.database.lastTimePlaces
import ca.gureet.kitae.database.setLabels
import ca.gureet.kitae.exercises.ExerciseNoteSheet
import ca.gureet.kitae.exercises.NoteRow
import ca.gureet.kitae.model.AppSettings
import ca.gureet.kitae.model.WeightFormatter
import ca.gureet.kitae.muscles.MuscleLine
import ca.gureet.kitae.muscles.MuscleWork
import ca.gureet.kitae.ui.components.Hairline
import ca.gureet.kitae.ui.components.Caption
import ca.gureet.kitae.ui.components.ConfirmDialog
import ca.gureet.kitae.ui.components.KamaeIcon
import ca.gureet.kitae.ui.components.MauveButton
import ca.gureet.kitae.ui.components.Swipeable
import ca.gureet.kitae.ui.theme.KitaeType
import ca.gureet.kitae.ui.theme.kitaeColors
import java.text.DecimalFormatSymbols
import kotlinx.coroutines.delay
import kotlinx.coroutines.withTimeoutOrNull
import kotlinx.datetime.TimeZone

/** What the workout's screen does with the workout. */
interface WorkoutActions {
    fun minimize()
    fun discard()
    fun finish(mode: FinishMode, addNewSets: Boolean)
    fun toggleDone(setId: Long)
    fun updateSet(setId: Long, draft: SetDraft)
    fun addSet(exerciseId: Long)

    /** Adds an exercise to the workout with the sets of the last time it was done. */
    fun addExercise(exerciseId: Long)

    /** Swaps an exercise for another in this workout only, the new one taking the sets left to do. */
    fun replaceExercise(exerciseId: Long, replacementId: Long)

    /** Skips one of the day's exercises for this workout, or brings it back. */
    fun setSkipped(exerciseId: Long, skipped: Boolean)

    fun deleteSet(setId: Long)

    /** Puts back the set deleted last, as Undo does. */
    fun undoDelete()

    /** Stops offering Undo for the deletion [number] once its seconds are up. */
    fun forgetDeleted(number: Int)

    /** Gives a set's weight to its exercise's undone sets of its type after it, as All remaining does. */
    fun copyWeightToRemaining(setId: Long)

    /** Takes an exercise added during the workout out of it, with its sets. */
    fun removeExercise(exerciseId: Long)
    fun pauseRest()
    fun resumeRest()
    fun addRest(seconds: Int)
    fun skipRest()

    /** Saves an exercise's note; an empty one deletes it. */
    fun saveNote(exerciseId: Long, note: String)
}

/** The phone's decimal separator, which Settings › Decimals › Auto follows. */
fun phoneDecimalSeparator(): Char = DecimalFormatSymbols.getInstance().decimalSeparator

/** The time now, ticking every second, unless [frozen] gives one, as screenshots do. */
@Composable
fun rememberNow(frozen: Long? = null): Long {
    var now by remember { mutableLongStateOf(frozen ?: System.currentTimeMillis()) }
    if (frozen == null) {
        LaunchedEffect(Unit) {
            while (true) {
                now = System.currentTimeMillis()
                delay(1000 - now % 1000)
            }
        }
    }
    return frozen ?: now
}

/** When the workout started, or the start of its day for workouts from before times were kept. */
val WorkoutState.startedAt: Long
    get() = workout.startedAt ?: EpochDay.start(workout.date, TimeZone.currentSystemDefault()).toEpochMilliseconds()

/**
 * The workout, over the tabs (the iPhone's `WorkoutView`): its exercises and sets, typed in place,
 * with the rest timer and Finish at the bottom, or the steps above the keyboard while typing.
 */
@Composable
fun WorkoutScreen(
    workout: WorkoutState,
    settings: AppSettings,
    actions: WorkoutActions,
    restsFinished: Int = 0,
    frozenNow: Long? = null,
    onOpen: (Route) -> Unit = {},
    library: Library? = null,
    notes: Map<Long, String> = emptyMap(),
    saveProblems: Int = 0,
    bestsReached: Int = 0,
) {
    val colors = kitaeColors
    var noteFor by remember { mutableStateOf<Exercise?>(null) }
    val now = rememberNow(frozenNow)
    val focusManager = LocalFocusManager.current
    val haptics = LocalHapticFeedback.current
    var focused by remember { mutableStateOf<FieldKey?>(null) }
    var optionsFor by remember { mutableStateOf<Long?>(null) }
    var question by remember { mutableStateOf<FinishQuestion?>(null) }
    var confirmDiscard by remember { mutableStateOf(false) }
    val formatter = remember(settings.unit, settings.decimals) { WeightFormatter(settings.unit, settings.decimals, phoneDecimalSeparator()) }
    val list = rememberLazyListState()
    val dayName = workout.dayName ?: stringResource(R.string.workout)

    LaunchedEffect(list.isScrollInProgress) { if (list.isScrollInProgress) focusManager.clearFocus() }
    val finishedBefore = remember { restsFinished }
    LaunchedEffect(restsFinished) { if (restsFinished > finishedBefore) haptics.performHapticFeedback(HapticFeedbackType.LongPress) }
    // The set whose weight was changed last, which the keyboard bar offers to give to the remaining sets.
    var changedWeight by remember { mutableStateOf<Long?>(null) }

    // Undo for 5 seconds after a set is deleted, and word of a change that couldn't be saved, as the
    // iPhone's notices above its bottom bar.
    val snackbars = remember { SnackbarHostState() }
    val setDeleted = stringResource(R.string.set_deleted)
    val undo = stringResource(R.string.undo)
    val couldntSave = stringResource(R.string.couldnt_save_change)
    val deleted = workout.deleted
    LaunchedEffect(deleted?.number) {
        if (deleted == null) return@LaunchedEffect
        val result = withTimeoutOrNull(UNDO_MILLIS) {
            snackbars.showSnackbar(setDeleted, actionLabel = undo, duration = SnackbarDuration.Indefinite)
        }
        when (result) {
            SnackbarResult.ActionPerformed -> actions.undoDelete()
            null -> actions.forgetDeleted(deleted.number)
            SnackbarResult.Dismissed -> Unit
        }
    }
    val problemsBefore = remember { saveProblems }
    LaunchedEffect(saveProblems) {
        if (saveProblems > problemsBefore) {
            haptics.performHapticFeedback(HapticFeedbackType.Reject)
            snackbars.showSnackbar(couldntSave, duration = SnackbarDuration.Short)
        }
    }
    // A light tap after the tick's own when the set ticked is a new best, marked on its row.
    val reachedBefore = remember { bestsReached }
    LaunchedEffect(bestsReached) { if (bestsReached > reachedBefore) haptics.performHapticFeedback(HapticFeedbackType.SegmentTick) }
    BackHandler(enabled = focused == null) { actions.minimize() }

    BoxWithConstraints(
        Modifier
            .fillMaxSize()
            .background(colors.paper)
            .pointerInput(Unit) { detectTapGestures { focusManager.clearFocus() } },
    ) {
        val narrow = maxWidth < 380.dp
        Column(Modifier.fillMaxSize()) {
            Header(
                workout,
                dayName,
                now,
                typing = focused != null,
                onMinimize = actions::minimize,
                onDiscard = { confirmDiscard = true },
                onEdit = { planId, dayId -> onOpen(Route.PlanEditor(planId, dayId)) },
            )
            LazyColumn(
                Modifier.fillMaxWidth(),
                state = list,
                contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 160.dp),
                verticalArrangement = Arrangement.spacedBy(20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
            ) {
                items(workout.exercises, key = { it.exercise.id }) { exercise ->
                    ExerciseSection(
                        exercise,
                        workout.bestSetIds,
                        formatter,
                        focused,
                        onFocus = { focused = it },
                        onOptions = { optionsFor = it },
                        onOpen = { onOpen(Route.ExercisePage(exercise.exercise.id)) },
                        actions,
                        onWeightChanged = { changedWeight = it },
                        Modifier.widthIn(max = 600.dp),
                        work = library?.muscles?.work(exercise.exercise),
                        note = notes[exercise.exercise.id],
                        lastTime = workout.lastTimes[exercise.exercise.id],
                        onNote = {
                            focusManager.clearFocus()
                            noteFor = exercise.exercise
                        },
                        isSkipped = exercise.exercise.id in workout.skipped,
                        onReplace = {
                            focusManager.clearFocus()
                            onOpen(Route.ReplacePicker(exercise.exercise.id))
                        },
                    )
                }
                item(key = "add") {
                    Column(Modifier.widthIn(max = 600.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        if (workout.exercises.isEmpty()) EmptyWorkoutHint()
                        AddExerciseButton(onClick = {
                            focusManager.clearFocus()
                            onOpen(Route.WorkoutPicker)
                        })
                    }
                }
            }
        }
        if (focused == null) {
            BottomBar(workout, now, narrow, actions, snackbars, onFinish = {
                question = FinishQuestion.first(workout.progress, startingAnotherDay = false)
                if (question == null) actions.finish(FinishMode.KeepSkipped, false)
            })
        } else {
            KeyboardBar(
                workout.exercises,
                focused!!,
                formatter,
                actions::updateSet,
                onDone = { focusManager.clearFocus() },
                snackbars = snackbars,
                changedWeight = changedWeight,
                onWeightChanged = { changedWeight = it },
                remainingLike = workout.progress::remainingLike,
                onAllRemaining = actions::copyWeightToRemaining,
            )
        }
    }

    val options = optionsFor?.let { id -> workout.exercises.firstNotNullOfOrNull { exercise -> exercise.sets.firstOrNull { it.id == id }?.let { exercise to it } } }
    if (options != null) {
        val (exercise, set) = options
        SetOptionsSheet(
            exercise,
            set,
            settings.defaultRestSeconds,
            onType = { type -> actions.updateSet(set.id, set.draft().copy(type = type)) },
            onRest = { seconds -> actions.updateSet(set.id, set.draft().copy(restSeconds = seconds)) },
            onDelete = {
                optionsFor = null
                actions.deleteSet(set.id)
            },
            onDismiss = { optionsFor = null },
        )
    }
    noteFor?.let { exercise ->
        ExerciseNoteSheet(exercise.name, notes[exercise.id], onSave = { actions.saveNote(exercise.id, it) }, onDismiss = { noteFor = null })
    }
    question?.let { asked ->
        FinishQuestionDialog(
            asked,
            dayName,
            workout.progress.addedDoneCount,
            onQuestion = { question = it },
            onFinish = actions::finish,
            hasDay = workout.dayId != null,
            hasDoneSwaps = workout.progress.hasDoneSwaps,
        )
    }
    if (confirmDiscard) {
        AlertDialog(
            onDismissRequest = { confirmDiscard = false },
            title = { Text(stringResource(R.string.discard_workout_question)) },
            text = { Text(stringResource(R.string.discard_workout_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmDiscard = false
                    actions.discard()
                }) { Text(stringResource(R.string.discard), color = colors.error) }
            },
            dismissButton = { TextButton(onClick = { confirmDiscard = false }) { Text(stringResource(R.string.cancel)) } },
            containerColor = colors.field,
        )
    }
}

@Composable
private fun Header(
    workout: WorkoutState,
    dayName: String,
    now: Long,
    typing: Boolean,
    onMinimize: () -> Unit,
    onDiscard: () -> Unit,
    onEdit: (planId: Long, dayId: Long) -> Unit,
) {
    val colors = kitaeColors
    var menuOpen by remember { mutableStateOf(false) }
    Row(
        Modifier
            .fillMaxWidth()
            .background(if (typing) colors.card else colors.paper)
            .statusBarsPadding()
            .height(64.dp)
            .padding(horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(100.dp)) {
            IconButton(onClick = onMinimize) { KamaeIcon(R.drawable.ic_chevron_down, stringResource(R.string.minimize_workout), tint = colors.inkSoft) }
        }
        Column(Modifier.weight(1f), horizontalAlignment = Alignment.CenterHorizontally) {
            Text(
                dayName,
                Modifier.semantics { heading() },
                color = colors.ink,
                style = KitaeType.workoutTitle,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                textAlign = TextAlign.Center,
            )
            val progress = workout.progress
            Text(
                pluralStringResource(R.plurals.workout_progress, progress.setCount, clockText(now - workout.startedAt), progress.doneCount, progress.setCount),
                color = colors.inkSoft,
                style = KitaeType.sectionCaption,
                maxLines = 1,
            )
        }
        Row(Modifier.width(100.dp), horizontalArrangement = Arrangement.End) {
            val planId = workout.workout.planId
            val dayId = workout.dayId
            if (planId != null && dayId != null && workout.dayName != null) {
                IconButton(onClick = { onEdit(planId, dayId) }) {
                    KamaeIcon(R.drawable.ic_edit, stringResource(R.string.edit_named, dayName), tint = colors.inkSoft)
                }
            }
            Box {
                IconButton(onClick = { menuOpen = true }) { KamaeIcon(R.drawable.ic_more, stringResource(R.string.more_options), tint = colors.inkSoft) }
                DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                    DropdownMenuItem(
                        text = { Text(stringResource(R.string.discard_workout), color = colors.error) },
                        leadingIcon = { KamaeIcon(R.drawable.ic_delete, null, tint = colors.error) },
                        onClick = {
                            menuOpen = false
                            onDiscard()
                        },
                    )
                }
            }
        }
    }
}

@Composable
private fun ExerciseSection(
    exercise: WorkoutExercise,
    bestSetIds: Set<Long>,
    formatter: WeightFormatter,
    focused: FieldKey?,
    onFocus: (FieldKey?) -> Unit,
    onOptions: (Long) -> Unit,
    onOpen: () -> Unit,
    actions: WorkoutActions,
    onWeightChanged: (Long) -> Unit,
    modifier: Modifier = Modifier,
    work: MuscleWork? = null,
    note: String? = null,
    lastTime: ExerciseSession? = null,
    onNote: () -> Unit = {},
    isSkipped: Boolean = false,
    onReplace: () -> Unit = {},
) {
    val colors = kitaeColors
    var removing by remember { mutableStateOf(false) }
    if (removing) {
        ConfirmDialog(
            title = stringResource(R.string.remove_exercise_question, exercise.exercise.name),
            text = pluralStringResource(R.plurals.remove_exercise_text, exercise.sets.size, exercise.sets.size),
            confirm = stringResource(R.string.remove_from_workout),
            onConfirm = { actions.removeExercise(exercise.exercise.id) },
            onDismiss = { removing = false },
        )
    }
    // Collapsed, the card shows only its name and how many of its sets are done. Kept while the
    // workout's screen is, not in the database.
    var collapsed by rememberSaveable(exercise.exercise.id) { mutableStateOf(false) }
    Column(
        modifier
            .fillMaxWidth()
            .background(colors.card, RoundedCornerShape(24.dp))
            .padding(10.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        Row(verticalAlignment = Alignment.Top) {
            // The name, which opens its page, its muscles under it, then its note, which opens to
            // change it; or, collapsed, how many of its sets are done.
            Column(Modifier.weight(1f).padding(top = 2.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Row(
                    Modifier
                        .clip(RoundedCornerShape(12.dp))
                        .clickable(onClickLabel = stringResource(R.string.shows_exercise), role = Role.Button, onClick = onOpen)
                        .padding(start = 4.dp, top = 2.dp, end = 8.dp, bottom = 2.dp),
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Text(
                        exercise.exercise.name,
                        Modifier.weight(1f, fill = false).semantics { heading() },
                        color = colors.olive,
                        style = KitaeType.sectionTitle,
                    )
                    KamaeIcon(R.drawable.ic_chevron_forward, null, tint = colors.inkFaint, size = 16.dp)
                }
                if (collapsed) {
                    Text(
                        stringResource(R.string.sets_done_of, exercise.sets.count { it.isDone }, exercise.sets.size),
                        Modifier.padding(start = 4.dp),
                        color = colors.inkSoft,
                        style = KitaeType.sectionCaption,
                    )
                } else {
                    if (work != null) MuscleLine(work, Modifier.padding(start = 4.dp, end = 8.dp))
                    if (note != null) NoteRow(note, onClick = onNote, compact = true)
                    if (isSkipped) SkippedRow(exercise.sets.count { !it.isDone }, onClick = { actions.setSkipped(exercise.exercise.id, false) })
                }
            }
            val collapseLabel = stringResource(if (collapsed) R.string.show_sets_of else R.string.hide_sets_of, exercise.exercise.name)
            IconButton(onClick = { collapsed = !collapsed }, modifier = Modifier.size(48.dp)) {
                KamaeIcon(
                    R.drawable.ic_chevron_down,
                    collapseLabel,
                    Modifier.rotate(if (collapsed) 0f else 180f),
                    tint = colors.inkSoft,
                    size = 20.dp,
                )
            }
            ExerciseMenu(exercise, isSkipped, actions, onReplace, onRemove = { removing = true })
        }
        if (!collapsed) {
            SetRows(exercise, bestSetIds, formatter, focused, onFocus, onOptions, actions, onWeightChanged, lastTime, isSkipped)
            AddSetButton(exercise.exercise.name, onClick = { actions.addSet(exercise.exercise.id) })
        }
    }
}

/**
 * An exercise's ⋯ (the iPhone's `WorkoutView`): any exercise can be swapped for another in this
 * workout. The day's can be skipped, and the ones added during the workout taken out again.
 */
@Composable
private fun ExerciseMenu(
    exercise: WorkoutExercise,
    isSkipped: Boolean,
    actions: WorkoutActions,
    onReplace: () -> Unit,
    onRemove: () -> Unit,
) {
    val colors = kitaeColors
    Box {
        var menuOpen by remember { mutableStateOf(false) }
        IconButton(onClick = { menuOpen = true }, modifier = Modifier.size(48.dp)) {
            KamaeIcon(R.drawable.ic_more, stringResource(R.string.more_for, exercise.exercise.name), tint = colors.inkSoft)
        }
        DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
            DropdownMenuItem(
                text = { Text(stringResource(R.string.replace)) },
                leadingIcon = { KamaeIcon(R.drawable.ic_swap, null) },
                onClick = {
                    menuOpen = false
                    onReplace()
                },
            )
            when {
                !exercise.isInDay -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.remove_from_workout), color = colors.error) },
                    leadingIcon = { KamaeIcon(R.drawable.ic_delete, null, tint = colors.error) },
                    onClick = {
                        menuOpen = false
                        onRemove()
                    },
                )
                isSkipped -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.dont_skip)) },
                    leadingIcon = { KamaeIcon(R.drawable.ic_skip, null) },
                    onClick = {
                        menuOpen = false
                        actions.setSkipped(exercise.exercise.id, false)
                    },
                )
                else -> DropdownMenuItem(
                    text = { Text(stringResource(R.string.skip_exercise)) },
                    leadingIcon = { KamaeIcon(R.drawable.ic_skip, null) },
                    onClick = {
                        menuOpen = false
                        actions.setSkipped(exercise.exercise.id, true)
                    },
                )
            }
        }
    }
}

/** The labels over an exercise's sets, then each set's row, beside what that set was last time. */
@Composable
private fun SetRows(
    exercise: WorkoutExercise,
    bestSetIds: Set<Long>,
    formatter: WeightFormatter,
    focused: FieldKey?,
    onFocus: (FieldKey?) -> Unit,
    onOptions: (Long) -> Unit,
    actions: WorkoutActions,
    onWeightChanged: (Long) -> Unit,
    lastTime: ExerciseSession?,
    isSkipped: Boolean,
) {
    val colors = kitaeColors
    val types = exercise.sets.map { SetType.fromStored(it.type) }
    val labels = setLabels(types)
    val lastSets = lastTime?.sets.orEmpty()
    val lastPlaces = lastTimePlaces(types, lastSets.map { it.type })
    // A skipped exercise shows only what was done of it.
    if (exercise.sets.any { !isSkipped || it.isDone }) SetColumnLabels(exercise.exercise, formatter.unit, showsLastTime = true)
    exercise.sets.forEachIndexed { index, set ->
        if (isSkipped && !set.isDone) return@forEachIndexed
        // Swiping a set away deletes it, as in the plan editor.
        key(set.id) {
            Swipeable(onSwiped = { actions.deleteSet(set.id) }, shape = RoundedCornerShape(16.dp), background = colors.card) {
                SetRow(
                    set,
                    labels[index],
                    exercise.exercise,
                    formatter,
                    focused,
                    onFocus,
                    onOptions = { onOptions(set.id) },
                    onChange = {
                        if (it.weightKg != set.weightKg) onWeightChanged(set.id)
                        actions.updateSet(set.id, it)
                    },
                    onToggleDone = { actions.toggleDone(set.id) },
                    isBest = set.id in bestSetIds,
                    showsLastTime = true,
                    lastTime = lastSets.getOrNull(lastPlaces[index]),
                )
            }
        }
    }
}

/** Under an exercise's sets: adds one, starting as that set was last time (`Workouts.addSetLikeLast`). */
@Composable
private fun AddSetButton(name: String, onClick: () -> Unit) {
    val colors = kitaeColors
    val label = stringResource(R.string.add_set_to, name)
    Surface(
        onClick = onClick,
        modifier = Modifier.fillMaxWidth().padding(top = 2.dp).heightIn(min = 48.dp).semantics { contentDescription = label },
        shape = RoundedCornerShape(14.dp),
        color = colors.oliveSoft,
        contentColor = colors.onOliveSoft,
    ) {
        Row(
            Modifier.padding(vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KamaeIcon(R.drawable.ic_add, null, tint = colors.onOliveSoft, size = 18.dp)
            Text(stringResource(R.string.add_set), fontWeight = FontWeight.SemiBold)
        }
    }
}

@Composable
private fun BoxScope.BottomBar(
    workout: WorkoutState,
    now: Long,
    narrow: Boolean,
    actions: WorkoutActions,
    snackbars: SnackbarHostState,
    onFinish: () -> Unit,
) {
    val colors = kitaeColors
    Box(
        Modifier
            .align(Alignment.BottomCenter)
            .fillMaxWidth()
            .background(Brush.verticalGradient(0f to colors.paper.copy(alpha = 0f), 0.5f to colors.paper.copy(alpha = 0.86f), 1f to colors.paper))
            .navigationBarsPadding()
            .padding(start = 16.dp, end = 16.dp, top = 56.dp, bottom = 16.dp),
        contentAlignment = Alignment.BottomCenter,
    ) {
        val rest = workout.rest
        // The snackbar goes above the rest timer and Finish, so it never covers them.
        Column(Modifier.widthIn(max = 600.dp).fillMaxWidth()) {
            WorkoutSnackbars(snackbars)
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (rest.isActive) {
                    RestBar(rest, now, actions::pauseRest, actions::resumeRest, actions::addRest, actions::skipRest, Modifier.weight(1f))
                    FinishButton(onFinish, Modifier.width(if (narrow) 58.dp else 96.dp), showsText = false)
                } else {
                    FinishButton(onFinish, Modifier.weight(1f), showsText = true)
                }
            }
        }
    }
}

@Composable
private fun FinishButton(onClick: () -> Unit, modifier: Modifier, showsText: Boolean) {
    val colors = kitaeColors
    MauveButton(onClick = onClick, modifier = modifier) {
        KamaeIcon(R.drawable.ic_check, if (showsText) null else stringResource(R.string.finish_workout), tint = colors.onMauve)
        if (showsText) Text(stringResource(R.string.finish), style = KitaeType.bigButton.copy(fontSize = KitaeType.bigButton.fontSize * 16 / 17))
    }
}

/**
 * Above the keyboard: −5, −2.5, +2.5 and +5 for a weight, −1 and +1 for reps, and Done (the
 * iPhone's `SetKeyboardBar`). For the workout, and for a past one being fixed ([exercises] are its
 * sets, [onChange] saves one). In the workout, once a weight is changed ([changedWeight]), All
 * remaining above them gives it to the sets [remainingLike] lists, its exercise's sets still to
 * do of its type, and [snackbars] show over it. A past workout's sets are all done, so it offers
 * none.
 */
@Composable
internal fun BoxScope.KeyboardBar(
    exercises: List<WorkoutExercise>,
    focused: FieldKey,
    formatter: WeightFormatter,
    onChange: (Long, SetDraft) -> Unit,
    onDone: () -> Unit,
    snackbars: SnackbarHostState? = null,
    changedWeight: Long? = null,
    onWeightChanged: (Long) -> Unit = {},
    remainingLike: (Long) -> List<WorkoutSet> = { emptyList() },
    onAllRemaining: (Long) -> Unit = {},
) {
    val colors = kitaeColors
    val set = exercises.flatMap { it.sets }.firstOrNull { it.id == focused.setId }
    val offersAllRemaining = set != null && focused.isWeight && changedWeight == set.id &&
        remainingLike(set.id).any { it.weightKg != set.weightKg }
    Column(Modifier.align(Alignment.BottomCenter).fillMaxWidth().imePadding()) {
        if (snackbars != null) WorkoutSnackbars(snackbars, Modifier.padding(horizontal = 16.dp))
        if (offersAllRemaining && set != null) {
            Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp), horizontalArrangement = Arrangement.End) {
                Surface(
                    onClick = { onAllRemaining(set.id) },
                    shape = CircleShape,
                    color = colors.field,
                    contentColor = colors.olive,
                ) {
                    Text(
                        stringResource(R.string.all_remaining),
                        Modifier.padding(horizontal = 16.dp, vertical = 10.dp),
                        fontWeight = FontWeight.SemiBold,
                    )
                }
            }
        }
        Hairline(start = 0.dp)
        Row(
            Modifier.fillMaxWidth().height(56.dp).background(colors.card).padding(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(6.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (set != null) {
                if (focused.isWeight) {
                    for (step in listOf(-5.0, -2.5, 2.5, 5.0)) {
                        StepButton(formatter.step(step)) {
                            onWeightChanged(set.id)
                            val shown = maxOf(formatter.unit.fromKilograms(set.weightKg) + step, 0.0)
                            onChange(set.id, set.draft(weightKg = formatter.unit.toKilograms(shown)))
                        }
                    }
                } else {
                    for (step in listOf(-1, 1)) {
                        StepButton(if (step < 0) "−1" else "+1") { onChange(set.id, set.draft(reps = maxOf(set.reps + step, 0))) }
                    }
                }
            }
            Box(Modifier.weight(1f))
            Surface(onClick = onDone, shape = CircleShape, color = colors.olive, contentColor = colors.onOlive) {
                Text(stringResource(R.string.keyboard_done), Modifier.padding(horizontal = 18.dp, vertical = 10.dp))
            }
        }
    }
}

/** The workout's snackbars, for Undo and for changes that couldn't be saved, with room under them. */
@Composable
private fun WorkoutSnackbars(snackbars: SnackbarHostState, modifier: Modifier = Modifier) {
    SnackbarHost(snackbars, modifier) { data -> Snackbar(data, Modifier.padding(bottom = 8.dp)) }
}

@Composable
internal fun StepButton(text: String, onClick: () -> Unit) {
    val colors = kitaeColors
    Surface(onClick = onClick, shape = CircleShape, color = colors.field, contentColor = colors.ink) {
        Text(text, Modifier.padding(horizontal = 14.dp, vertical = 9.dp), style = KitaeType.step)
    }
}

/** Under a skipped exercise's name: how many of its sets are left for Finish to keep as skipped. Tapping it brings them back. */
@Composable
private fun SkippedRow(left: Int, onClick: () -> Unit) {
    val colors = kitaeColors
    Row(
        Modifier
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClickLabel = stringResource(R.string.brings_sets_back), role = Role.Button, onClick = onClick)
            .padding(start = 4.dp, top = 2.dp, end = 8.dp, bottom = 2.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        KamaeIcon(R.drawable.ic_skip, null, tint = colors.inkSoft, size = 16.dp)
        Text(pluralStringResource(R.plurals.skipped_sets, left, left), color = colors.inkSoft, fontSize = 13.sp, lineHeight = 18.sp)
    }
}

/** What an empty workout shows until it has an exercise. */
@Composable
private fun EmptyWorkoutHint() {
    Column(Modifier.padding(start = 8.dp, end = 8.dp, top = 16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        Caption(stringResource(R.string.caption_empty_workout))
        Text(stringResource(R.string.empty_workout_text), color = kitaeColors.inkSoft, fontSize = 15.sp)
    }
}

/** Adds an exercise to this workout. If the workout has a day, Finish asks whether its sets join the day. */
@Composable
private fun AddExerciseButton(onClick: () -> Unit) {
    val colors = kitaeColors
    Surface(onClick = onClick, shape = CircleShape, color = colors.field, contentColor = colors.olive, modifier = Modifier.fillMaxWidth()) {
        Row(
            Modifier.heightIn(min = 54.dp).padding(horizontal = 20.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            KamaeIcon(R.drawable.ic_add, null, tint = colors.olive, size = 20.dp)
            Text(stringResource(R.string.add_exercise), color = colors.olive, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        }
    }
}

/** How long Undo stays after a set is deleted, as on the iPhone. */
private const val UNDO_MILLIS = 5_000L
