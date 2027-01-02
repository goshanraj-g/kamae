// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.app

import ca.gureet.kitae.database.DoneSet
import ca.gureet.kitae.database.Exercise
import ca.gureet.kitae.database.ExerciseDraft
import ca.gureet.kitae.database.ExerciseProgress
import ca.gureet.kitae.database.ExerciseRecords
import ca.gureet.kitae.database.ExerciseSearch
import ca.gureet.kitae.database.ExerciseSession
import ca.gureet.kitae.database.HistoryMonth
import ca.gureet.kitae.database.MuscleGroup
import ca.gureet.kitae.database.NewBest
import ca.gureet.kitae.database.PlanWithDays
import ca.gureet.kitae.database.SearchEntry
import ca.gureet.kitae.database.SetDraft
import ca.gureet.kitae.database.WorkoutExercise
import ca.gureet.kitae.database.WorkoutSummary
import ca.gureet.kitae.database.estimatedMax
import ca.gureet.kitae.model.BodyProfile
import ca.gureet.kitae.motion.ExerciseMotions
import ca.gureet.kitae.muscles.ExerciseMuscles

/** Kitae's muscle maps and animations, read from the app's files once it has started. */
class Library(val muscles: ExerciseMuscles, val motions: ExerciseMotions)

/** A past workout as its page shows it (the iPhone's `WorkoutRecord`). */
data class WorkoutRecord(
    val summary: WorkoutSummary,
    val exercises: List<WorkoutExercise>,
    /** The workout of the same day before it that had a set done. */
    val previousId: Long?,
)

/** Every exercise, with the sets of each one's last workout. */
data class ExerciseList(
    val exercises: List<Exercise>,
    val lastSessions: Map<Long, ExerciseSession> = emptyMap(),
    /** The exercises done most recently, newest first, for the picker and to break ties in a search. */
    val recentIds: List<Long> = emptyList(),
    /** How a search finds them, with the library's other names for its exercises. */
    val exerciseSearch: ExerciseSearch = ExerciseSearch.none,
)

/** What an exercise's page shows (the iPhone's `ExercisePage`). */
data class ExerciseDetails(
    val exercise: Exercise,
    /** Newest first. */
    val history: List<ExerciseSession>,
) {
    /** Every workout's best, which decides what the page shows around the chart. */
    val progress = ExerciseProgress(history, exercise.isIsometric, exercise.usesWeight, exercise.isAssisted)
    val records = ExerciseRecords(history, exercise.isAssisted)

    /** The chart's line: [metric] over [range], counted back from [today]. */
    fun chart(metric: ExerciseProgress.Metric, range: ExerciseProgress.Range, today: Long) =
        ExerciseProgress(history, exercise.isIsometric, exercise.usesWeight, exercise.isAssisted, metric, range, today)

    /** Lifts with weight show their best weight at each rep count; holds and reps alone don't. */
    val showsRepRecords: Boolean
        get() = progress.measure.isWeight && !exercise.isIsometric && records.byReps.isNotEmpty()

    /** The highest estimated one-rep max of any working set, in kilograms. */
    val bestEstimatedMax: Double? = history.flatMap { it.sets }.mapNotNull(::estimatedMax).maxOrNull()

    /**
     * The two records that matter most for the exercise, in the row under the chart: the heaviest
     * set and the estimated one-rep max for a lift, the least help and the most reps on an
     * assisted machine, and the most reps or longest hold and the workouts without weight. None
     * before the first workout.
     */
    val headlineRecords: List<HeadlineRecord>
        get() {
            if (history.isEmpty()) return emptyList()
            val most = if (exercise.isIsometric) HeadlineRecord.LongestHold else HeadlineRecord.MostReps
            return when (progress.measure) {
                ExerciseProgress.Measure.Weight -> listOfNotNull(
                    HeadlineRecord.Heaviest.takeIf { records.best != null },
                    when {
                        ExerciseProgress.Metric.EstimatedMax in progress.metrics && bestEstimatedMax != null -> HeadlineRecord.EstimatedMax
                        records.mostReps != null -> most
                        else -> null
                    },
                )
                ExerciseProgress.Measure.Help ->
                    listOfNotNull(HeadlineRecord.LeastHelp.takeIf { records.best != null }, most.takeIf { records.mostReps != null })
                ExerciseProgress.Measure.Reps, ExerciseProgress.Measure.Seconds ->
                    listOfNotNull(most.takeIf { records.mostReps != null }, HeadlineRecord.Workouts)
            }
        }

    /** Whether [fold] is open before anyone taps it: How to, for an exercise never done. */
    fun opensFolded(fold: ExerciseFold): Boolean = fold == ExerciseFold.HowTo && history.isEmpty()
}

/** A record in the row under an exercise's chart. */
enum class HeadlineRecord { Heaviest, LeastHelp, EstimatedMax, MostReps, LongestHold, Workouts }

/** A row of an exercise's page that's closed until it's tapped. */
enum class ExerciseFold { BestByReps, HowTo, Recent }

/** Where the pages' data comes from: the database, or samples in the screen tests. */
interface PageSource {
    /** Every workout, by month, and their done sets for the energy each used. */
    suspend fun history(): HistoryPage

    suspend fun workoutRecord(id: Long): WorkoutRecord?

    /** Every exercise; [recent] of them also as done most recently. */
    suspend fun exerciseList(recent: Int = 0): ExerciseList

    suspend fun exerciseDetails(id: Long): ExerciseDetails?

    suspend fun plan(id: Long): PlanWithDays?

    /** You's totals and the last 16 weeks, with weeks starting on [firstWeekday] (1 for Sunday). */
    suspend fun youData(today: Long, firstWeekday: Int): YouData

    /** A finished workout's summary, with the records it beat when [withBests]. */
    suspend fun workoutDone(id: Long, withBests: Boolean): WorkoutDone?
}

/** History's workouts, by month, and their done sets for the energy each used. */
data class HistoryPage(val months: List<HistoryMonth>, val sets: Map<Long, List<DoneSet>> = emptyMap())

/** A finished workout's summary (the iPhone's `WorkoutDoneView`): its done sets and the records it beat. */
data class WorkoutDone(val summary: WorkoutSummary, val sets: List<DoneSet>, val bests: List<NewBest> = emptyList())

/** The weigh-ins and what people say about themselves (the iPhone's `BodyView`). */
interface BodyActions {
    /** Saves a weigh-in on [date]; one already on that day, or [replacingId], gives way to it. */
    fun saveWeighIn(date: Long, weightKg: Double?, bodyFatPercent: Double?, replacingId: Long?)

    fun deleteWeighIn(id: Long)

    fun saveProfile(profile: BodyProfile)
}

/** Settings, and this phone's backups. Folders and files are Android's content URIs. */
interface SettingsActions {
    fun updateSettings(change: (ca.gureet.kitae.model.AppSettings) -> ca.gureet.kitae.model.AppSettings)

    fun setBackupFolder(uri: String)

    fun backUpNow()

    /** Checks a backup, then asks whether to restore it. */
    fun openBackup(uri: String)

    fun restoreBackup()

    fun cancelRestore()

    fun dismissBackupProblem()

    fun resetKamae()

    /** The welcome is done: the list of plans opens if no plan is followed yet. */
    fun finishWelcome()

    fun setTextSize(size: TextSize?)
}

/**
 * Changes made outside the workout: past workouts, exercises and plans. Names that can't be used
 * are thrown as the shared module's `NameProblemException`, to show beside the name.
 */
interface EditActions {
    fun deleteWorkout(id: Long)

    /** Saves a new exercise, or changes exercise [id]. Returns its id. */
    suspend fun saveExercise(draft: ExerciseDraft, id: Long?): Long

    fun deleteExercise(id: Long)

    suspend fun createPlan(name: String): Long

    suspend fun renamePlan(planId: Long, name: String)

    fun deletePlan(planId: Long)

    suspend fun addDay(planId: Long, name: String): Long

    suspend fun renameDay(dayId: Long, name: String)

    fun deleteDay(dayId: Long)

    fun orderDays(dayIds: List<Long>)

    /** Adds an exercise to a day with the sets done last time, or three new ones. */
    suspend fun addExerciseToDay(dayId: Long, exerciseId: Long): Long

    fun removeFromDay(dayExerciseId: Long)

    fun orderExercises(dayExerciseIds: List<Long>)

    /** Adds a set like [last], the exercise's last one; a warm-up is followed by a standard set. */
    fun addPlannedSet(dayExerciseId: Long, last: SetDraft?)

    fun updatePlannedSet(plannedSetId: Long, set: SetDraft)

    fun deletePlannedSet(plannedSetId: Long)
}

/** The order of the muscle chips, and of the sections of exercises (`ExerciseGroups.swift`). */
val muscleOrder = listOf(
    MuscleGroup.Chest, MuscleGroup.UpperBack, MuscleGroup.Lats, MuscleGroup.Shoulders,
    MuscleGroup.Biceps, MuscleGroup.Triceps, MuscleGroup.Forearms, MuscleGroup.Traps, MuscleGroup.LowerBack,
    MuscleGroup.Core, MuscleGroup.Quads, MuscleGroup.Hamstrings, MuscleGroup.Glutes, MuscleGroup.Adductors,
    MuscleGroup.Abductors, MuscleGroup.Calves,
)

/** The exercises of one muscle, as a section of a list. [muscle] is null for ones Kamae doesn't know. */
data class ExerciseGroup(val muscle: MuscleGroup?, val exercises: List<Exercise>)

/** How many of the exercises done lately break ties between equally good matches in a search. */
const val RECENT_IN_SEARCH = 50

/**
 * What a list of exercises shows for a search and a muscle (`ExerciseGroups.swift`): with no
 * search, [groups] in sections by muscle; while searching, the [matches] best first; and when a
 * search finds nothing, the [suggestions] whose names are close to it, if any.
 */
data class ExerciseResults(
    val groups: List<ExerciseGroup> = emptyList(),
    val matches: List<Exercise> = emptyList(),
    val suggestions: List<Exercise> = emptyList(),
) {
    /** Nothing to list, not even a name close to the search: the screen only offers to make one. */
    val isEmpty: Boolean
        get() = groups.isEmpty() && matches.isEmpty() && suggestions.isEmpty()
}

/**
 * The exercises of [list] that [muscle] narrows it to and [search] finds. A search ranks them in
 * one list with the shared `ExerciseSearch`, the ones done lately first among equals.
 */
fun exerciseResults(list: ExerciseList, muscle: MuscleGroup?, search: String): ExerciseResults {
    val exercises = list.exercises.filter { muscle == null || it.muscle == muscle }
    val query = search.trim()
    if (query.isEmpty()) return ExerciseResults(groups = exerciseGroups(exercises))
    val entries = exercises.map { SearchEntry(it.id, it.name, it.libraryKey) }
    val byId = exercises.associateBy { it.id }
    val matches = list.exerciseSearch.rank(entries, query, list.recentIds).mapNotNull { byId[it] }
    if (matches.isNotEmpty()) return ExerciseResults(matches = matches)
    return ExerciseResults(suggestions = list.exerciseSearch.suggestions(entries, query).mapNotNull { byId[it] })
}

/** [exercises] in sections by muscle, in the chips' order, then the ones Kamae doesn't know. */
fun exerciseGroups(exercises: List<Exercise>): List<ExerciseGroup> {
    val groups = muscleOrder.mapNotNull { group ->
        exercises.filter { it.muscle == group }.takeIf { it.isNotEmpty() }?.let { ExerciseGroup(group, it) }
    }
    val others = exercises.filter { it.muscle == null }
    return if (others.isEmpty()) groups else groups + ExerciseGroup(null, others)
}
