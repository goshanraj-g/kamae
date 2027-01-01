// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

/** A set's type. The stored names are Kitae for Android's, so backups stay compatible. */
enum class SetType(val stored: String) {
    Warmup("Warmup"),
    Standard("Standard"),
    Failure("Failure"),
    Drop("Drop"),
    RestPause("RestPause"),
    ;

    /** The letter its sets show, like W; standard sets show none. */
    val letter: String?
        get() = when (this) {
            Warmup -> "W"
            Standard -> null
            Failure -> "F"
            Drop -> "D"
            RestPause -> "R"
        }

    companion object {
        /** A type as it's stored. One this version doesn't know counts as standard. */
        fun fromStored(stored: String): SetType = entries.firstOrNull { it.stored == stored } ?: Standard
    }
}

/**
 * What screen readers call sets of these [types], in order: the type, then the set's place among
 * the sets of that type, so "Warm-up set 1", "Set 1", "Set 2", "Failure set 1". Sets show no
 * numbers, only their type's [SetType.letter], so this is what tells them apart out loud.
 */
fun setNames(types: List<SetType>): List<String> {
    val counts = mutableMapOf<SetType, Int>()
    return types.map { type ->
        val number = (counts[type] ?: 0) + 1
        counts[type] = number
        val kind = when (type) {
            SetType.Warmup -> "Warm-up set"
            SetType.Standard -> "Set"
            SetType.Failure -> "Failure set"
            SetType.Drop -> "Drop set"
            SetType.RestPause -> "Rest-pause set"
        }
        "$kind $number"
    }
}

/** A set's values before it's saved. Weights are always kilograms. */
data class SetDraft(
    val reps: Int,
    val weightKg: Double,
    val type: SetType = SetType.Standard,
    /** Rest after this set. Null uses the exercise's rest, or the default. */
    val restSeconds: Int? = null,
)

/**
 * Sets of these [types], in order, with an exercise's values from [lastTime], as an exercise
 * swapped in during a workout starts (`Workouts.replaceExercise`). Each takes the set of its type
 * at the same place last time, else the last one of its type, else the last working set, then
 * keeps the type it's asked for. With nothing from last time, each is [fallback].
 */
fun setsLike(types: List<SetType>, lastTime: List<SetDraft>, fallback: SetDraft): List<SetDraft> {
    val working = lastTime.filter { it.type != SetType.Warmup }.ifEmpty { lastTime }
    val counts = mutableMapOf<SetType, Int>()
    return types.map { type ->
        val place = counts[type] ?: 0
        counts[type] = place + 1
        val same = lastTime.filter { it.type == type }
        val like = if (same.isNotEmpty()) same[minOf(place, same.lastIndex)] else working.lastOrNull() ?: fallback
        like.copy(type = type)
    }
}

/**
 * New places that put the warm-ups in front of the other sets, keeping each group's order, as
 * the iPhone's `warmupsFirstSlots` does: each of [items] (in their current order) that moves,
 * with the place it moves to.
 */
internal fun <T> warmupsFirst(items: List<T>, slot: (T) -> Int, isWarmup: (T) -> Boolean): List<Pair<T, Int>> {
    val slots = items.map(slot)
    val wanted = items.filter(isWarmup) + items.filterNot(isWarmup)
    return wanted.mapIndexedNotNull { index, item -> if (slot(item) == slots[index]) null else item to slots[index] }
}

/**
 * The sets a weight typed into the one at [index] carries to with "All remaining", in [items]
 * (one exercise's sets, in order): those after it that aren't done and are of its type, so done
 * sets keep what was lifted and a drop set's weight doesn't reach the standard sets. A warm-up's
 * weight carries to none, so warm-ups are never changed this way.
 */
internal fun <T> remainingOfType(items: List<T>, index: Int, type: (T) -> SetType, isDone: (T) -> Boolean): List<T> {
    val from = items.getOrNull(index) ?: return emptyList()
    val ofType = type(from)
    if (ofType == SetType.Warmup) return emptyList()
    return items.drop(index + 1).filter { !isDone(it) && type(it) == ofType }
}
