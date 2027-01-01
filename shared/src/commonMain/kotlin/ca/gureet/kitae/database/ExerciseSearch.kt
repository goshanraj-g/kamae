// SPDX-License-Identifier: GPL-3.0-or-later

package ca.gureet.kitae.database

import kotlin.math.abs

/** One exercise as search sees it. [libraryKey] is null for people's own exercises. */
data class SearchEntry(val id: Long, val name: String, val libraryKey: String?)

/**
 * Finds exercises by what people type in the exercise picker, the same on both phones
 * (`ExerciseGroups.swift` on the iPhone, `Pages.kt` on Android). Kitae's own exercises are found
 * by their name or by any of their other names, [aliases] by library key (like "rdl" for
 * Romanian Deadlift); people's own exercises by their name alone.
 *
 * The words can come in any order, cut short ("bulg"), in the plural or not, with or without
 * their hyphens and spaces ("pulldown", "pull-down"), with gym short forms ("db" for dumbbell),
 * and, when nothing else matches, with a typo.
 *
 * It's plain Kotlin with nothing from Room, so it's tested on its own, and it only reads what
 * it's given, so it can be used from any thread.
 */
class ExerciseSearch(aliases: Map<String, List<String>>) {
    private val aliases: Map<String, List<Text>> =
        aliases.mapValues { (_, names) -> names.map(::Text).filter { it.compact.isNotEmpty() } }

    /**
     * Ids of the entries that match [query], best first. A blank query matches nothing (empty list).
     * [recentIds] are exercises done most recently, newest first; they break ties between equally
     * good matches.
     */
    fun rank(entries: List<SearchEntry>, query: String, recentIds: List<Long> = emptyList()): List<Long> {
        val search = Query.of(query) ?: return emptyList()
        val recent = recency(recentIds)
        return entries
            .mapNotNull { entry -> place(entry, search)?.let { Ranked(entry, it.tier, it.run, recent, it.normalName) } }
            .sortedWith(Ranked.order)
            .map { it.entry.id }
    }

    /**
     * For the no-results screen: up to [limit] ids of entries close to [query] (typo distance),
     * best first. Empty when [rank] would find something, or nothing is close.
     */
    fun suggestions(entries: List<SearchEntry>, query: String, limit: Int = 3): List<Long> {
        if (limit <= 0) return emptyList()
        val search = Query.of(query) ?: return emptyList()
        if (entries.any { place(it, search) != null }) return emptyList()
        val recent = recency(emptyList())
        return entries
            .mapNotNull { entry ->
                val name = Text(entry.name)
                val distance = (listOf(name) + others(entry)).mapNotNull { distance(search, it) }.minOrNull()
                distance?.let { Ranked(entry, it, 0, recent, name.normal) }
            }
            .sortedWith(Ranked.order)
            .take(limit)
            .map { it.entry.id }
    }

    /** The entry's other names: none for people's own exercises. */
    private fun others(entry: SearchEntry): List<Text> = entry.libraryKey?.let { aliases[it] }.orEmpty()

    /** How well [entry] matches, or null if it doesn't. */
    private fun place(entry: SearchEntry, query: Query): Place? {
        val name = Text(entry.name)
        val others = others(entry)
        // 1 and 2: the whole name, or a whole other name, spaces aside.
        if (name.compact == query.text.compact) return Place(EXACT_NAME, 0, name.normal)
        if (others.any { it.compact == query.text.compact }) return Place(EXACT_ALIAS, 0, name.normal)

        // 3 and 4: every word, whole or begun. Other names that match can still show the words
        // came in the name's order, so "db incline" puts Incline Dumbbell Press ("db incline
        // bench") ahead of Incline Dumbbell Flyes.
        val nameRun = wordRun(query, name.words, typos = false)
        val otherRun = others.maxOfOrNull { wordRun(query, it.words, typos = false) } ?: NO_MATCH
        if (nameRun != NO_MATCH) return Place(NAME_WORDS, maxOf(nameRun, otherRun), name.normal)
        if (otherRun != NO_MATCH) return Place(ALIAS_WORDS, otherRun, name.normal)

        // 5: the letters of the query somewhere in the name's, spaces aside.
        val texts = listOf(name) + others
        if (texts.any { query.text.compact in it.compact }) {
            val atStart = texts.any { it.compact.startsWith(query.text.compact) }
            return Place(COMPACT, if (atStart) 1 else 0, name.normal)
        }

        // 6: the words again, allowing a typo in each.
        val typoRun = texts.maxOf { wordRun(query, it.words, typos = true) }
        if (typoRun != NO_MATCH) return Place(TYPO, typoRun, name.normal)
        return null
    }

    /**
     * Whether every query word matches a word (or two or three run together) of [words]: if so,
     * how many of the query's words match [words] from its start, one after the other, and if
     * not, [NO_MATCH].
     */
    private fun wordRun(query: Query, words: List<String>, typos: Boolean): Int {
        if (words.isEmpty()) return NO_MATCH
        for (word in query.words) {
            val found = word.forms.any { tokens -> words.indices.any { sequenceAt(tokens, words, it, typos) >= 0 } }
            if (!found) return NO_MATCH
        }
        var run = 0
        var at = 0
        for (word in query.words) {
            if (at >= words.size) break
            val end = word.forms.maxOf { sequenceAt(it, words, at, typos) }
            if (end < 0) break
            run++
            at = end
        }
        return run
    }

    /** Where [tokens], one after the other, match [words] from [start]: the index past them, or -1. */
    private fun sequenceAt(tokens: List<String>, words: List<String>, start: Int, typos: Boolean): Int {
        var at = start
        for (token in tokens) {
            if (at >= words.size) return -1
            at = matchAt(token, words, at, typos)
            if (at < 0) return -1
        }
        return at
    }

    /**
     * Where a query word [token] matches [words] from [start]: the index past the words it
     * matched, or -1. It matches a word it begins or equals, in the plural or not, or two or three
     * words run together ("pulldown" for "pull down"); with [typos], also one it's a typo or two
     * away from.
     */
    private fun matchAt(token: String, words: List<String>, start: Int, typos: Boolean): Int {
        val word = words[start]
        if (word.startsWith(token) || samePlural(token, word)) return start + 1
        if (token.length > word.length && token.startsWith(word)) {
            var joined = word
            for (end in start + 1 until minOf(words.size, start + 3)) {
                joined += words[end]
                if (joined.startsWith(token) || samePlural(token, joined)) return end + 1
            }
        }
        if (typos) {
            val allowed = typoLimit(token.length)
            if (allowed == 0) return -1
            if (typoDistance(token, word, allowed) <= allowed) return start + 1
            // A typo in a word that's still being typed: "romai" for "romanian".
            if (word.length > token.length && typoDistance(token, word.substring(0, token.length), allowed) <= allowed) {
                return start + 1
            }
            if (start + 1 < words.size && typoDistance(token, word + words[start + 1], allowed) <= allowed) {
                return start + 2
            }
        }
        return -1
    }

    /**
     * How far the query is from [text] for a suggestion: the typos it takes for every query word
     * to match one of the text's words, or for the whole query to be the whole text, spaces
     * aside. Null when that's more than a suggestion allows.
     */
    private fun distance(query: Query, text: Text): Int? {
        var total = 0
        var wordsClose = text.words.isNotEmpty()
        for (word in query.words) {
            val best = word.forms.minOf { tokens -> tokens.sumOf { token -> closest(token, text.words) } }
            if (best == FAR) {
                wordsClose = false
                break
            }
            total += best
        }
        val whole = query.text.compact
        val wholeAllowed = looseLimit(whole.length)
        val wholeDistance = typoDistance(whole, text.compact, wholeAllowed).takeIf { it <= wholeAllowed }
        return when {
            wordsClose && wholeDistance != null -> minOf(total, wholeDistance)
            wordsClose -> total
            else -> wholeDistance
        }
    }

    /** The fewest typos between [token] and one of [words], or the start of one; [FAR] if none is close. */
    private fun closest(token: String, words: List<String>): Int {
        val allowed = looseLimit(token.length)
        var best = FAR
        for (word in words) {
            val whole = typoDistance(token, word, allowed)
            val begun = if (word.length > token.length) typoDistance(token, word.substring(0, token.length), allowed) else FAR
            val distance = minOf(whole, begun)
            if (distance <= allowed && distance < best) best = distance
        }
        return best
    }

    private fun recency(recentIds: List<Long>): Map<Long, Int> {
        val recent = HashMap<Long, Int>()
        recentIds.forEachIndexed { index, id -> if (id !in recent) recent[id] = index }
        return recent
    }

    /** How well an entry matches: its [tier] (lower is better) and how many words match in order from the start. */
    private class Place(val tier: Int, val run: Int, val normalName: String)

    private class Ranked(val entry: SearchEntry, val tier: Int, val run: Int, recency: Map<Long, Int>, val normalName: String) {
        /** Where it is among the exercises done most recently, if it's there. */
        val recent = recency[entry.id] ?: Int.MAX_VALUE

        companion object {
            /** Best tier first; then more words in order from the start, done more recently, shorter, by name. */
            val order: Comparator<Ranked> = compareBy<Ranked> { it.tier }
                .thenByDescending { it.run }
                .thenBy { it.recent }
                .thenBy { it.entry.name.length }
                .thenBy { it.normalName }
                .thenBy { it.entry.id }
        }
    }

    /** A name as search compares it: lowercase, without accents or punctuation, in words and run together. */
    private class Text(original: String) {
        val normal: String = normalise(original)
        val words: List<String> = if (normal.isEmpty()) emptyList() else normal.split(' ')
        val compact: String = normal.replace(" ", "")
    }

    /** One word of a query, with the words it stands for when it's a short form: "db", or "dumbbell". */
    private class QueryWord(val forms: List<List<String>>)

    private class Query(val text: Text, val words: List<QueryWord>) {
        companion object {
            /** The query, or null when it has nothing to search for. */
            fun of(query: String): Query? {
                val text = Text(query)
                if (text.compact.isEmpty()) return null
                return Query(text, text.words.map { word -> QueryWord(listOfNotNull(listOf(word), shortForms[word])) })
            }
        }
    }

    companion object {
        /** Search with no aliases, for tests and previews. */
        val none: ExerciseSearch = ExerciseSearch(emptyMap())

        private const val EXACT_NAME = 1
        private const val EXACT_ALIAS = 2
        private const val NAME_WORDS = 3
        private const val ALIAS_WORDS = 4
        private const val COMPACT = 5
        private const val TYPO = 6

        private const val NO_MATCH = -1
        private const val FAR = Int.MAX_VALUE / 4

        /** Gym short forms, and the words they stand for. */
        private val shortForms: Map<String, List<String>> = mapOf(
            "db" to listOf("dumbbell"),
            "bb" to listOf("barbell"),
            "ez" to listOf("ez", "bar"),
            "kb" to listOf("kettlebell"),
            "sm" to listOf("smith", "machine"),
            "bw" to listOf("bodyweight"),
            "tri" to listOf("tricep"),
            "bi" to listOf("bicep"),
        )

        /** The typos a query word may have in [rank]: none under 4 letters, 1 up to 7, then 2. */
        private fun typoLimit(length: Int): Int = when {
            length < 4 -> 0
            length < 8 -> 1
            else -> 2
        }

        /** The typos a query word may have in a suggestion, a little more than in [rank]. */
        private fun looseLimit(length: Int): Int = when {
            length < 3 -> 0
            length < 5 -> 1
            length < 8 -> 2
            else -> 3
        }

        /**
         * Lowercase, with common accents taken off, and everything but letters and digits (hyphens,
         * apostrophes, slashes, dots) a space, one between each word.
         */
        private fun normalise(text: String): String {
            val out = StringBuilder(text.length)
            var space = false
            for (char in text.lowercase()) {
                val plain = unaccented(char)
                if (plain != null) {
                    if (space && out.isNotEmpty()) out.append(' ')
                    space = false
                    out.append(plain)
                } else if (char.isLetterOrDigit()) {
                    if (space && out.isNotEmpty()) out.append(' ')
                    space = false
                    out.append(char)
                } else {
                    space = true
                }
            }
            return out.toString()
        }

        /** A lowercase letter without its accent, or null when it has none. */
        private fun unaccented(char: Char): String? = when (char) {
            'à', 'á', 'â', 'ã', 'ä', 'å', 'ā' -> "a"
            'ç', 'č' -> "c"
            'è', 'é', 'ê', 'ë', 'ē' -> "e"
            'ì', 'í', 'î', 'ï', 'ī' -> "i"
            'ñ' -> "n"
            'ò', 'ó', 'ô', 'õ', 'ö', 'ø', 'ō' -> "o"
            'ù', 'ú', 'û', 'ü', 'ū' -> "u"
            'ý', 'ÿ' -> "y"
            'š' -> "s"
            'ž' -> "z"
            'ß' -> "ss"
            'æ' -> "ae"
            'œ' -> "oe"
            else -> null
        }

        /** Whether two words are the same but for a plural "s" or "es" on words longer than 3 letters. */
        private fun samePlural(a: String, b: String): Boolean {
            if (a == b) return true
            val aS = singular(a, "s")
            val aEs = singular(a, "es")
            val bS = singular(b, "s")
            val bEs = singular(b, "es")
            return a == bS || a == bEs || b == aS || b == aEs ||
                (aS != null && (aS == bS || aS == bEs)) || (aEs != null && (aEs == bS || aEs == bEs))
        }

        private fun singular(word: String, ending: String): String? =
            if (word.length > 3 && word.endsWith(ending)) word.substring(0, word.length - ending.length) else null

        /**
         * The typos between [a] and [b] (letters added, taken out, changed, or two swapped), counted
         * only as far as [limit]: anything more comes back as more than [limit].
         */
        private fun typoDistance(a: String, b: String, limit: Int): Int {
            if (a == b) return 0
            if (abs(a.length - b.length) > limit) return limit + 1
            var before = IntArray(b.length + 1)
            var previous = IntArray(b.length + 1) { it }
            var current = IntArray(b.length + 1)
            for (i in 1..a.length) {
                current[0] = i
                var rowBest = current[0]
                for (j in 1..b.length) {
                    val cost = if (a[i - 1] == b[j - 1]) 0 else 1
                    var value = minOf(previous[j] + 1, current[j - 1] + 1, previous[j - 1] + cost)
                    if (i > 1 && j > 1 && a[i - 1] == b[j - 2] && a[i - 2] == b[j - 1]) {
                        value = minOf(value, before[j - 2] + 1)
                    }
                    current[j] = value
                    if (value < rowBest) rowBest = value
                }
                if (rowBest > limit) return limit + 1
                val spare = before
                before = previous
                previous = current
                current = spare
            }
            return previous[b.length]
        }
    }
}
