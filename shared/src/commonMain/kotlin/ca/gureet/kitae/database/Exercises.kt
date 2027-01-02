// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import androidx.room3.Dao
import androidx.room3.Query
import androidx.room3.SkipQueryVerification
import androidx.room3.Transaction

/**
 * The exercises Kitae knows, its own and people's, read and written as the iPhone does
 * (`Exercises.swift`), which does it the way Kitae for Android does.
 */
@Dao
abstract class Exercises {
    @Query("SELECT * FROM `exercises` ORDER BY `name` COLLATE NOCASE ASC, `id` ASC")
    abstract suspend fun all(): List<Exercise>

    @Query("SELECT * FROM `exercises` WHERE `id` = :id")
    abstract suspend fun exercise(id: Long): Exercise?

    /** Adds an exercise and returns its id. Names are unique, whatever their case. */
    @Transaction
    open suspend fun create(draft: ExerciseDraft): Long =
        insertExercise(
            name = usableName(draft.name, excludingId = null),
            target = draft.muscle.stored,
            reference = savedReference(draft.reference),
            isIsometric = draft.isIsometric,
            usesWeight = draft.usesWeight,
            restSeconds = draft.restSeconds,
            instructions = savedInstructions(draft.instructions),
        )

    /** Saves an exercise's details. */
    @Transaction
    open suspend fun update(id: Long, draft: ExerciseDraft) {
        updateExercise(
            id = id,
            name = usableName(draft.name, excludingId = id),
            target = draft.muscle.stored,
            reference = savedReference(draft.reference),
            isIsometric = draft.isIsometric,
            usesWeight = draft.usesWeight,
            restSeconds = draft.restSeconds,
            instructions = savedInstructions(draft.instructions),
        )
    }

    /** Deletes an exercise: it goes from every plan, its sets from past workouts, and its note. */
    @Transaction
    open suspend fun delete(id: Long) {
        deleteExercise(id)
        deleteNote(id)
    }

    /** The sets of an exercise done in each workout, newest first. */
    @Transaction
    open suspend fun history(exerciseId: Long): List<ExerciseSession> {
        val sessions = mutableListOf<ExerciseSession>()
        for (row in doneSetsOf(exerciseId)) {
            val last = sessions.lastOrNull()
            if (last?.id == row.workoutId) {
                sessions[sessions.lastIndex] = last.copy(sets = last.sets + row.draft)
            } else {
                sessions += ExerciseSession(row.workoutId, row.date, row.dayName, listOf(row.draft))
            }
        }
        return sessions
    }

    /**
     * The records a workout's sets beat, exercise by exercise in the order they were done, each
     * against every earlier workout (see [NewBest.find]).
     */
    @Transaction
    open suspend fun newBests(workoutId: Long): List<NewBest> =
        doneExerciseIds(workoutId).flatMap { id ->
            val exercise = exercise(id) ?: return@flatMap emptyList()
            NewBest.find(exercise, history(id), workoutId)
        }

    /**
     * The done sets of the workout in progress, [exercises] as its screen has them, to mark
     * "New best" (see [NewBest.bestSetIds]), in screen order.
     */
    @Transaction
    open suspend fun bestSetIds(workoutId: Long, exercises: List<WorkoutExercise>): List<Long> =
        exercises.filter { exercise -> exercise.sets.any { it.isDone } }.flatMap { exercise ->
            NewBest.bestSetIds(exercise, history(exercise.exercise.id), workoutId)
        }

    @Query(
        """
        SELECT `exerciseId`
        FROM `sets`
        WHERE `sessionId` = :workoutId AND `isCompleted` = 1
        GROUP BY `exerciseId`
        ORDER BY MIN(`order`), MIN(`id`)
        """,
    )
    protected abstract suspend fun doneExerciseIds(workoutId: Long): List<Long>

    /**
     * The exercises done most recently, at most [limit] of them: the newest workout's in the order
     * they were done, then the ones before it.
     */
    open suspend fun recentIds(limit: Int): List<Long> = recentlyDoneIds().distinct().take(limit)

    @Query(
        """
        SELECT `sets`.`exerciseId`
        FROM `sets`
        INNER JOIN `sessions` ON `sessions`.`id` = `sets`.`sessionId`
        WHERE `sets`.`isCompleted` = 1
        ORDER BY `sessions`.`date` DESC, `sessions`.`id` DESC, `sets`.`order` ASC, `sets`.`id` ASC
        """,
    )
    protected abstract suspend fun recentlyDoneIds(): List<Long>

    /** For each exercise, by id, the sets done in the newest workout that had any. */
    @Transaction
    open suspend fun lastSessions(): Map<Long, ExerciseSession> {
        val last = HashMap<Long, ExerciseSession>()
        for (row in allDoneSets()) {
            val session = last[row.exerciseId]
            if (session == null) {
                last[row.exerciseId] = ExerciseSession(row.workoutId, row.date, sets = listOf(row.draft))
            } else if (session.id == row.workoutId) {
                last[row.exerciseId] = session.copy(sets = session.sets + row.draft)
            }
        }
        return last
    }

    /**
     * What each of [exerciseIds] was the last time it was done, for the line under it during the
     * workout [workoutId]: the sets done in the newest finished workout but that one, of any day,
     * without warm-ups. A workout where only its warm-ups were done doesn't count. Exercises never
     * done before aren't in it. The iPhone reads it the same way (`Exercises.lastTimes`).
     */
    @Transaction
    open suspend fun lastTimes(exerciseIds: List<Long>, workoutId: Long): Map<Long, ExerciseSession> {
        if (exerciseIds.isEmpty()) return emptyMap()
        val last = HashMap<Long, ExerciseSession>()
        for (row in workSetsDoneOutside(exerciseIds, workoutId)) {
            val session = last[row.exerciseId]
            if (session == null) {
                last[row.exerciseId] = ExerciseSession(row.workoutId, row.date, row.dayName, listOf(row.draft))
            } else if (session.id == row.workoutId) {
                last[row.exerciseId] = session.copy(sets = session.sets + row.draft)
            }
        }
        return last
    }

    /** The name, trimmed, if no other exercise has it. Case doesn't make a name different. */
    private suspend fun usableName(name: String, excludingId: Long?): String {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) throw NameProblemException(NameProblem.Empty)
        if (exerciseNamed(trimmed, excludingId)) throw NameProblemException(NameProblem.ExerciseTaken)
        return trimmed
    }

    @Query("SELECT EXISTS (SELECT 1 FROM `exercises` WHERE `name` = :name COLLATE NOCASE AND `id` IS NOT :excludingId)")
    protected abstract suspend fun exerciseNamed(name: String, excludingId: Long?): Boolean

    @Query(
        """
        INSERT INTO `exercises` (`name`, `target`, `reference`, `isIsometric`, `usesWeight`, `restSeconds`, `instructions`)
        VALUES (:name, :target, :reference, :isIsometric, :usesWeight, :restSeconds, :instructions)
        """,
    )
    protected abstract suspend fun insertExercise(
        name: String,
        target: String,
        reference: String?,
        isIsometric: Boolean,
        usesWeight: Boolean,
        restSeconds: Int?,
        instructions: String?,
    ): Long

    @Query(
        """
        UPDATE `exercises`
        SET `name` = :name, `target` = :target, `reference` = :reference, `isIsometric` = :isIsometric,
        `usesWeight` = :usesWeight, `restSeconds` = :restSeconds, `instructions` = :instructions
        WHERE `id` = :id
        """,
    )
    protected abstract suspend fun updateExercise(
        id: Long,
        name: String,
        target: String,
        reference: String?,
        isIsometric: Boolean,
        usesWeight: Boolean,
        restSeconds: Int?,
        instructions: String?,
    )

    @Query("DELETE FROM `exercises` WHERE `id` = :id")
    protected abstract suspend fun deleteExercise(id: Long)

    // Kitae's own table, outside Room's schema (see ExerciseNotes).
    @SkipQueryVerification
    @Query("DELETE FROM `exercise_notes` WHERE `exerciseId` = :exerciseId")
    protected abstract suspend fun deleteNote(exerciseId: Long)

    @Query(
        """
        SELECT `sets`.`exerciseId`, `sets`.`sessionId` AS `workoutId`, `sessions`.`date`, `routines`.`name` AS `dayName`,
        `sets`.`reps`, `sets`.`weight`, `sets`.`type`, `sets`.`restSeconds`
        FROM `sets`
        INNER JOIN `sessions` ON `sessions`.`id` = `sets`.`sessionId`
        LEFT JOIN `routines` ON `routines`.`id` = `sessions`.`routineId`
        WHERE `sets`.`exerciseId` = :exerciseId
        AND `sets`.`isCompleted` = 1
        ORDER BY `sessions`.`date` DESC, `sessions`.`id` DESC, `sets`.`order` ASC, `sets`.`id` ASC
        """,
    )
    protected abstract suspend fun doneSetsOf(exerciseId: Long): List<DoneSetRow>

    @Query(
        """
        SELECT `sets`.`exerciseId`, `sets`.`sessionId` AS `workoutId`, `sessions`.`date`, NULL AS `dayName`,
        `sets`.`reps`, `sets`.`weight`, `sets`.`type`, `sets`.`restSeconds`
        FROM `sets`
        INNER JOIN `sessions` ON `sessions`.`id` = `sets`.`sessionId`
        WHERE `sets`.`isCompleted` = 1
        ORDER BY `sessions`.`date` DESC, `sessions`.`id` DESC, `sets`.`order` ASC, `sets`.`id` ASC
        """,
    )
    protected abstract suspend fun allDoneSets(): List<DoneSetRow>

    @Query(
        """
        SELECT `sets`.`exerciseId`, `sets`.`sessionId` AS `workoutId`, `sessions`.`date`, `routines`.`name` AS `dayName`,
        `sets`.`reps`, `sets`.`weight`, `sets`.`type`, `sets`.`restSeconds`
        FROM `sets`
        INNER JOIN `sessions` ON `sessions`.`id` = `sets`.`sessionId`
        LEFT JOIN `routines` ON `routines`.`id` = `sessions`.`routineId`
        WHERE `sets`.`exerciseId` IN (:exerciseIds)
        AND `sets`.`isCompleted` = 1
        AND `sets`.`type` != 'Warmup'
        AND `sessions`.`isFinished` = 1
        AND `sessions`.`id` != :workoutId
        ORDER BY `sessions`.`date` DESC, `sessions`.`id` DESC, `sets`.`order` ASC, `sets`.`id` ASC
        """,
    )
    protected abstract suspend fun workSetsDoneOutside(exerciseIds: List<Long>, workoutId: Long): List<DoneSetRow>

    companion object {
        /**
         * A reference as it's saved: trimmed, with https:// in front when it has no scheme, or
         * null when it's empty.
         */
        fun savedReference(text: String): String? {
            val trimmed = text.trim()
            if (trimmed.isEmpty()) return null
            return if ("://" in trimmed) trimmed else "https://$trimmed"
        }

        fun savedInstructions(text: String): String? = text.trim().ifEmpty { null }
    }
}

/** A done set as the exercise queries read it. */
data class DoneSetRow(
    val exerciseId: Long,
    val workoutId: Long,
    val date: Long,
    val dayName: String?,
    val reps: Int,
    val weight: Double,
    val type: String,
    val restSeconds: Int?,
) {
    val draft: SetDraft
        get() = SetDraft(reps, weight, SetType.fromStored(type), restSeconds)
}

/**
 * The muscle an exercise mainly works. The stored names are Kitae for Android's, and the last four
 * are Kitae's own. A version that doesn't know one of them files the exercise under "Other".
 * Lats and UpperBack stay apart as stored, but the apps show and pick both as one group, Back:
 * see [shown].
 */
enum class MuscleGroup(val stored: String) {
    Biceps("Biceps"),
    Triceps("Triceps"),
    Shoulders("Shoulders"),
    Quads("Quads"),
    Hamstrings("Hamstrings"),
    Calves("Calves"),
    Glutes("Glutes"),
    Core("Core"),
    Chest("Chest"),
    Traps("Traps"),
    Lats("Lats"),
    UpperBack("UpperBack"),
    Forearms("Forearms"),
    LowerBack("LowerBack"),
    Adductors("Adductors"),
    Abductors("Abductors"),
    ;

    /**
     * The group it's shown and picked under: Back, stored "UpperBack", for Lats too. Older
     * versions and upstream's app still tell them apart, so what's stored doesn't change.
     */
    val shown: MuscleGroup
        get() = if (this == Lats) UpperBack else this

    companion object {
        /** A muscle as it's stored, or null for one this version doesn't know. */
        fun fromStored(stored: String): MuscleGroup? = entries.firstOrNull { it.stored == stored }
    }
}

/** An exercise's details while they're being edited. */
data class ExerciseDraft(
    val name: String = "",
    val muscle: MuscleGroup = MuscleGroup.Chest,
    val isIsometric: Boolean = false,
    val usesWeight: Boolean = true,
    val restSeconds: Int? = null,
    val instructions: String = "",
    val reference: String = "",
) {
    constructor(exercise: Exercise) : this(
        name = exercise.name,
        muscle = exercise.muscle ?: MuscleGroup.Chest,
        isIsometric = exercise.isIsometric,
        usesWeight = exercise.usesWeight,
        restSeconds = exercise.restSeconds,
        instructions = exercise.instructions.orEmpty(),
        reference = exercise.reference.orEmpty(),
    )
}

/** The sets of one exercise done in one workout. */
data class ExerciseSession(
    /** The workout's id. */
    val id: Long,
    val date: Long,
    /** The day's name, while the day still exists. */
    val dayName: String? = null,
    val sets: List<SetDraft>,
) {
    /** The sets that count: warm-ups only count when nothing else was done. */
    val workSets: List<SetDraft>
        get() = sets.filter { it.type != SetType.Warmup }.ifEmpty { sets }

    val heaviest: SetDraft?
        get() = heaviestSet(workSets)

    /** On an assisted machine: the set with the least help. */
    val leastHelp: SetDraft?
        get() = leastHelpSet(workSets)

    val mostReps: Int
        get() = workSets.maxOfOrNull { it.reps } ?: 0

    /**
     * The set to show for it: the heaviest, the one with the least help on an assisted machine,
     * or the one with the most reps when the exercise doesn't use weight.
     */
    fun best(usesWeight: Boolean, assisted: Boolean = false): SetDraft? {
        if (!usesWeight) return workSets.maxByOrNull { it.reps }
        return if (assisted) leastHelp else heaviest
    }
}

/** The heaviest set, and of the heaviest, the one with the most reps. */
fun heaviestSet(sets: List<SetDraft>): SetDraft? =
    sets.maxWithOrNull(compareBy<SetDraft> { it.weightKg }.thenBy { it.reps })

/**
 * On an assisted machine, whose weight is the help it gives: the set with the least help, and of
 * those, the one with the most reps.
 */
fun leastHelpSet(sets: List<SetDraft>): SetDraft? =
    sets.maxWithOrNull(compareBy<SetDraft> { -it.weightKg }.thenBy { it.reps })

/** Sets above this many reps count as this many for an estimated one-rep max. */
const val ESTIMATE_MAX_REPS = 12

/**
 * The weight [set] suggests could be lifted once, by Epley's formula: the weight times one and a
 * thirtieth for each rep, with reps above [ESTIMATE_MAX_REPS] counted as that many, as high reps
 * say little about a single lift. A single is its own weight. Null for a set with no reps or no
 * weight, and for a warm-up, which isn't a working set.
 */
fun estimatedMax(set: SetDraft): Double? {
    if (set.type == SetType.Warmup || set.reps <= 0 || set.weightKg <= 0) return null
    if (set.reps == 1) return set.weightKg
    return set.weightKg * (1 + minOf(set.reps, ESTIMATE_MAX_REPS) / 30.0)
}

/** Of [sets], the one with the highest [estimatedMax], or null when none has one. */
fun estimatedMaxSet(sets: List<SetDraft>): SetDraft? =
    sets.filter { estimatedMax(it) != null }.maxWithOrNull(compareBy<SetDraft> { estimatedMax(it) }.thenBy { it.weightKg })

/**
 * How an exercise went over a stretch of time, for the chart on its page: the heaviest set each
 * time, or its estimated one-rep max, the least help on an assisted machine, or the most reps or
 * longest hold when it's done without weight. [history] is newest first, as [Exercises.history]
 * reads it. [range] counts back from [today]; with more workouts in it than [MAX_POINTS], each
 * point is the best of a week or a few (see [thinned]).
 */
class ExerciseProgress(
    history: List<ExerciseSession>,
    isIsometric: Boolean,
    usesWeight: Boolean = true,
    assisted: Boolean = false,
    metric: Metric = Metric.Best,
    range: Range = Range.All,
    today: Long = history.firstOrNull()?.date ?: 0,
) {
    enum class Measure {
        /** Kilograms lifted: the heaviest set's, or the estimated one-rep max (see [metric]). */
        Weight,

        /** An assisted machine's help, which goes down as people get stronger. */
        Help,
        Reps,
        Seconds,
        ;

        /** Kilograms, of weight or of help. */
        val isWeight: Boolean
            get() = this == Weight || this == Help
    }

    /** What the chart can follow for a lift: its best set, or its estimated one-rep max. */
    enum class Metric { Best, EstimatedMax }

    /** How far back the chart goes, in days; [All] goes back to the first workout. */
    enum class Range(val days: Int) {
        OneMonth(30),
        ThreeMonths(91),
        SixMonths(182),
        OneYear(365),
        All(0),
        ;

        /** Whether a workout on [date] is in the range ending on [today]. */
        fun contains(date: Long, today: Long): Boolean = this == All || date > today - days
    }

    data class Point(
        /** The workout's id. */
        val id: Long,
        val date: Long,
        /** Kilograms, reps or seconds. */
        val value: Double,
    )

    /**
     * What the chart's switch offers: an estimated one-rep max only for a lift with weight, not
     * for a hold, and not on an assisted machine, where less help is better.
     */
    val metrics: List<Metric>

    /** What the chart follows: [Metric.Best] when the one asked for isn't offered. */
    val metric: Metric

    val measure: Measure

    /** Oldest first. */
    val points: List<Point>

    init {
        // Weight counts when any workout had some, so the switch doesn't come and go with the range.
        val byWeight = usesWeight && history.any { (it.heaviest?.weightKg ?: 0.0) > 0 }
        metrics = if (byWeight && !assisted && !isIsometric) Metric.entries.toList() else listOf(Metric.Best)
        this.metric = if (metric in metrics) metric else Metric.Best
        measure = when {
            byWeight -> if (assisted) Measure.Help else Measure.Weight
            isIsometric -> Measure.Seconds
            else -> Measure.Reps
        }
        val shown = history.filter { range.contains(it.date, today) }.reversed()
        points = thinned(
            shown.mapNotNull { session ->
                val value = when (measure) {
                    // A workout of only warm-ups has no estimate.
                    Measure.Weight -> if (this.metric == Metric.EstimatedMax) {
                        session.sets.mapNotNull(::estimatedMax).maxOrNull() ?: return@mapNotNull null
                    } else {
                        session.heaviest?.weightKg ?: 0.0
                    }
                    Measure.Help -> session.leastHelp?.weightKg ?: 0.0
                    Measure.Reps, Measure.Seconds -> session.mostReps.toDouble()
                }
                Point(session.id, session.date, value)
            },
            lowerIsBetter = measure == Measure.Help,
        )
    }

    /** The last value less the first; less help shows as a drop. */
    val change: Double
        get() = (points.lastOrNull()?.value ?: 0.0) - (points.firstOrNull()?.value ?: 0.0)

    companion object {
        /** The most points the chart draws, so a year or more stays readable. */
        const val MAX_POINTS = 30

        /** The metric called [name], like "EstimatedMax", for Swift, which can't name it. */
        fun metricNamed(name: String): Metric = Metric.valueOf(name)

        /** The range called [name], like "OneMonth", for Swift, which can't name it. */
        fun rangeNamed(name: String): Range = Range.valueOf(name)

        /**
         * [points] (oldest first) as the chart draws them: as they are when there are at most
         * [MAX_POINTS], or else the best of each stretch of whole weeks from the first, one week
         * or as few more as it takes to fit. Each point stays the workout that was best, with its
         * id and day. On an assisted machine, where [lowerIsBetter], the best is the least help.
         */
        fun thinned(points: List<Point>, lowerIsBetter: Boolean = false): List<Point> {
            if (points.size <= MAX_POINTS) return points
            val first = points.first().date
            val weeks = (points.last().date - first) / 7 + 1
            val days = 7 * ((weeks + MAX_POINTS - 1) / MAX_POINTS)
            return points.groupBy { (it.date - first) / days }.values.map { stretch ->
                // The latest of equals, as the line ends on the newest.
                if (lowerIsBetter) stretch.asReversed().minBy { it.value } else stretch.asReversed().maxBy { it.value }
            }
        }

        /**
         * The range the chart opens on: three months, or the shortest longer one with two
         * workouts to draw a line between.
         */
        fun openingRange(history: List<ExerciseSession>, today: Long): Range =
            listOf(Range.ThreeMonths, Range.SixMonths, Range.OneYear).firstOrNull { range ->
                history.count { range.contains(it.date, today) } >= 2
            } ?: Range.All
    }
}

/** An exercise's best sets ever, from its [history] (newest first). */
class ExerciseRecords(history: List<ExerciseSession>, assisted: Boolean = false) {
    /**
     * The heaviest set, or on an assisted machine the one with the least help, with the most
     * reps among those.
     */
    val best: SetDraft?

    /**
     * The set with the most reps, or the longest hold, and the heaviest of those (on an assisted
     * machine, the one with the least help).
     */
    val mostReps: SetDraft?

    val workoutCount: Int = history.size

    /** The day of the workout with the best set, the latest if it was done more than once. */
    val bestDate: Long?

    /**
     * The best set at each rep count from 1 to [REP_RECORDS] that's been done, fewest reps first:
     * the heaviest, or on an assisted machine the one with the least help. Only working sets
     * count, never warm-ups, and on a lift with weight only sets with some. The exercise's page
     * shows them for lifts with weight.
     */
    val byReps: List<SetDraft>

    init {
        val sets = history.flatMap { it.workSets }
        best = if (assisted) leastHelpSet(sets) else heaviestSet(sets)
        bestDate = best?.let { best -> history.firstOrNull { best in it.workSets }?.date }
        val load = { set: SetDraft -> if (assisted) -set.weightKg else set.weightKg }
        mostReps = sets.maxWithOrNull(compareBy<SetDraft> { it.reps }.thenBy(load))
        byReps = history.flatMap { it.sets }
            .filter { it.type != SetType.Warmup && it.reps in 1..REP_RECORDS && (assisted || it.weightKg > 0) }
            .groupBy { it.reps }
            .map { (_, done) -> done.maxBy(load) }
            .sortedBy { it.reps }
    }

    companion object {
        /** The most reps the rep records go up to. */
        const val REP_RECORDS = 12
    }
}

/** A record one of a workout's sets beat, for the summary's new bests, as the iPhone has it. */
data class NewBest(
    val exercise: Exercise,
    val record: Record,
    /** The set that beat it. */
    val set: SetDraft,
    /** The best before it. */
    val previous: SetDraft,
) {
    /**
     * The records an exercise's page shows, which each app names. [EstimatedMax] is the best
     * estimated one-rep max (see [estimatedMax]).
     */
    enum class Record { Heaviest, LeastHelp, EstimatedMax, MostReps, LongestHold }

    companion object {
        /**
         * The records [workoutId], one of [history]'s workouts (newest first, as
         * [Exercises.history] reads it), beat. They're the ones on the exercise's page: the
         * heaviest set, the most weight first and then the most reps; and the most reps, which have
         * to go up, so a heavier set with the same reps counts once. Without weight, only the reps
         * or seconds count. None the first time an exercise is done, as there's nothing to beat,
         * and none from warm-ups. A lift with weight, not held and not on an assisted machine, also
         * has its estimated one-rep max, from working sets alone; it's left out when the set that
         * beat it is the one that beat the heaviest, which says the same.
         */
        fun find(exercise: Exercise, history: List<ExerciseSession>, workoutId: Long): List<NewBest> {
            val index = history.indexOfFirst { it.id == workoutId }
            if (index < 0) return emptyList()
            val sets = history[index].sets.filter { it.type != SetType.Warmup }
            val earlier = history.drop(index + 1).flatMap { it.workSets }
            if (sets.isEmpty() || earlier.isEmpty()) return emptyList()
            val reps = if (exercise.isIsometric) Record.LongestHold else Record.MostReps
            if (!exercise.usesWeight || (sets + earlier).none { it.weightKg > 0 }) {
                // A weight left from before the exercise stopped using weight doesn't count.
                val byReps = compareBy<SetDraft> { it.reps }
                val now = sets.maxWith(byReps)
                val before = earlier.maxWith(byReps)
                return if (now.reps > before.reps) listOf(NewBest(exercise, reps, now, before)) else emptyList()
            }
            val assisted = exercise.isAssisted
            // On an assisted machine, less help counts for more.
            val load = { set: SetDraft -> if (assisted) -set.weightKg else set.weightKg }
            val byLoad = compareBy<SetDraft>({ load(it) }, { it.reps })
            val byRepsThenLoad = compareBy<SetDraft>({ it.reps }, { load(it) })
            return buildList {
                val heaviest = sets.maxWith(byLoad)
                val heaviestBefore = earlier.maxWith(byLoad)
                val beatHeaviest = byLoad.compare(heaviestBefore, heaviest) < 0
                if (beatHeaviest) {
                    add(NewBest(exercise, if (assisted) Record.LeastHelp else Record.Heaviest, heaviest, heaviestBefore))
                }
                if (!assisted && !exercise.isIsometric) {
                    val top = estimatedMaxSet(sets)
                    val topBefore = estimatedMaxSet(history.drop(index + 1).flatMap { it.sets })
                    if (top != null && topBefore != null && estimatedMax(top)!! > estimatedMax(topBefore)!! + ESTIMATE_MARGIN &&
                        !(beatHeaviest && top == heaviest)
                    ) {
                        add(NewBest(exercise, Record.EstimatedMax, top, topBefore))
                    }
                }
                val most = sets.maxWith(byRepsThenLoad)
                val mostBefore = earlier.maxWith(byRepsThenLoad)
                if (most.reps > mostBefore.reps) add(NewBest(exercise, reps, most, mostBefore))
            }
        }

        /** How much an estimate has to go up by to count, so rounding doesn't make a record. */
        private const val ESTIMATE_MARGIN = 0.001

        /** The records a set's "New best" mark stands for: its weight, or its estimate. */
        private val marked = setOf(Record.Heaviest, Record.LeastHelp, Record.EstimatedMax)

        /**
         * The done sets of [exercise], in the workout in progress, to mark "New best" as they're
         * ticked: each set [find] would name for the heaviest set (the least help on an assisted
         * machine) or the estimated one-rep max, so the marks agree with the summary at Finish.
         * [history] is the exercise's, newest first, as [Exercises.history] reads it; this
         * workout's sets are taken from [exercise] as they are now. The ids are in screen order.
         */
        fun bestSetIds(exercise: WorkoutExercise, history: List<ExerciseSession>, workoutId: Long): List<Long> {
            val done = exercise.sets.filter { it.isDone }
            if (done.isEmpty()) return emptyList()
            val index = history.indexOfFirst { it.id == workoutId }
            val earlier = if (index < 0) history else history.drop(index + 1)
            val now = ExerciseSession(workoutId, history.getOrNull(index)?.date ?: 0, sets = done.map { it.asDraft() })
            val bests = find(exercise.exercise, listOf(now) + earlier, workoutId).filter { it.record in marked }
            return bests.mapNotNull { best -> done.firstOrNull { it.asDraft().sameAs(best.set) }?.id }.distinct()
                .sortedBy { id -> done.indexOfFirst { it.id == id } }
        }

        private fun WorkoutSet.asDraft() = SetDraft(reps, weightKg, SetType.fromStored(type))

        /** The same reps, weight and type; the rest doesn't count. */
        private fun SetDraft.sameAs(other: SetDraft) = reps == other.reps && weightKg == other.weightKg && type == other.type
    }
}
