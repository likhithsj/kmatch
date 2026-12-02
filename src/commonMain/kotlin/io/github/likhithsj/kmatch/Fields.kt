package io.github.likhithsj.kmatch

/*
 * Reusable prepared choices, with optional weighted fields.
 *
 * A thin layer over the scorers: a field's text is scored exactly as
 * the single-key extract* functions would score it, then multiplied by the
 * field's weight; the item takes its best weighted field.
 */

/**
 * One searchable field of an item: how to read its text ([selector]), how
 * much a match in it counts ([weight], in `(0, 1]`), and optionally its own
 * [scorer].
 *
 * ```kotlin
 * val fields = listOf(
 *     Field<Product>({ it.name }),                                           // weight 1.0
 *     Field<Product>({ it.tags.joinToString(" ") }, weight = 0.85,           // tags count for less
 *                    scorer = Scorers.TokenSetRatio),                        // ...and match as whole words
 * )
 * ```
 *
 * A weight below 1 is a tie-breaker and a ceiling at once: a perfect tag
 * match (100) becomes 85 and can no longer outrank a good name match. When
 * [scorer] is null the field uses the scorer of the extraction call. Fields
 * are searched through [prepareChoices].
 */
public class Field<T>(
    public val selector: (T) -> String,
    public val weight: Double = 1.0,
    public val scorer: Scorer? = null,
) {
    init {
        require(weight > 0.0 && weight <= 1.0) { "weight must be in (0, 1], was $weight" }
    }
}

/**
 * A result of field-based extraction.
 *
 * @property item the matched item.
 * @property score the ranking score: [rawScore] times the winning field's weight.
 * @property index the item's position in the input collection.
 * @property field index (into the `fields` list) of the field that won.
 * @property rawScore the winning field's text score, before its weight.
 */
public data class FieldMatch<T>(
    val item: T,
    val score: Double,
    val index: Int,
    val field: Int,
    val rawScore: Double,
)

/**
 * A collection made ready for repeated searching: every item's field texts
 * are read, run through the processor and converted once, here, instead of
 * on every query.
 *
 * Build it with [prepareChoices] when the collection changes (a menu loads,
 * a catalog refreshes), keep it, and call [extractTop] and friends on each
 * keystroke. For a
 * search-as-you-type box this removes the per-keystroke cost of processing
 * every choice, which is most of the work for short queries.
 *
 * Instances are immutable and safe to share between threads; each call does
 * its own per-query preparation. With a single key, scores and order are
 * identical to the corresponding `extract*` call on the raw collection.
 */
public class PreparedChoices<T> internal constructor(
    choices: Iterable<T>,
    fields: List<Field<T>>,
    private val processor: ((String) -> String)?,
) {
    // Both lists are copied: nothing the caller does to the collections it
    // passed in afterwards can reach a prepared instance.
    private val items: List<T> = choices.toList()
    private val fields: List<Field<T>> = fields.toList()

    /** Processed field texts, `[field][item]`; kept for custom scorers. */
    private val texts: List<List<String>>

    /** The same texts as code points, for the built-in scorers. */
    private val codePoints: List<List<IntArray>>

    init {
        require(this.fields.isNotEmpty()) { "fields must not be empty" }
        texts = this.fields.map { field ->
            items.map { item ->
                val key = field.selector(item)
                if (processor != null) processor(key) else key
            }
        }
        codePoints = texts.map { column -> column.map { it.toCodePoints() } }
    }

    /** Number of items. */
    public val size: Int get() = items.size

    /**
     * The best match for [query], or null when nothing reaches [scoreCutoff].
     * Ties go to the earlier item, as in the top-level `extractOne`.
     */
    public fun extractOne(
        query: String,
        scorer: Scorer = Scorers.WeightedRatio,
        scoreCutoff: Double? = null,
    ): FieldMatch<T>? {
        val scan = Scan(query, scorer, scoreCutoff)
        var best: FieldMatch<T>? = null
        var runningCutoff = scoreCutoff
        for (i in items.indices) {
            val match = scan.score(i, runningCutoff) ?: continue
            if (best == null || match.score > best.score) {
                best = match
                runningCutoff = match.score
                if (match.score == 100.0) break
            }
        }
        return best
    }

    /** The [limit] best matches, best first; ties keep input order. */
    public fun extractTop(
        query: String,
        limit: Int = 5,
        scorer: Scorer = Scorers.WeightedRatio,
        scoreCutoff: Double? = null,
    ): List<FieldMatch<T>> {
        require(limit >= 0) { "limit must be >= 0, was $limit" }
        if (limit == 0) return emptyList()
        return extractSorted(query, scorer, scoreCutoff).take(limit)
    }

    /** Every match reaching [scoreCutoff], best first; ties keep input order. */
    public fun extractSorted(
        query: String,
        scorer: Scorer = Scorers.WeightedRatio,
        scoreCutoff: Double? = null,
    ): List<FieldMatch<T>> =
        extractAll(query, scorer, scoreCutoff).sortedByDescending { it.score } // stable

    /** Every match reaching [scoreCutoff], in input order. */
    public fun extractAll(
        query: String,
        scorer: Scorer = Scorers.WeightedRatio,
        scoreCutoff: Double? = null,
    ): List<FieldMatch<T>> {
        val scan = Scan(query, scorer, scoreCutoff)
        val results = ArrayList<FieldMatch<T>>()
        for (i in items.indices) {
            val match = scan.score(i, scoreCutoff)
            if (match != null) results.add(match)
        }
        return results
    }

    /** One query against this collection: per-query preparation, done once. */
    private inner class Scan(query: String, defaultScorer: Scorer, scoreCutoff: Double?) {
        private val processedQuery = if (processor != null) processor(query) else query
        private val floor = scoreCutoff ?: 0.0
        private val scorers: List<Scorer> = fields.map { it.scorer ?: defaultScorer }
        private val prepared: List<PreparedScorer?>

        init {
            val queryCodePoints = processedQuery.toCodePoints()
            // Fields sharing a scorer share its preparation.
            val cache = ArrayList<Pair<Scorer, PreparedScorer?>>()
            prepared = scorers.map { s ->
                val hit = cache.firstOrNull { it.first === s }
                if (hit != null) hit.second
                else prepareScorer(s, queryCodePoints).also { cache.add(s to it) }
            }
        }

        /**
         * The item's best weighted field, or null when none reaches the
         * cutoff. [cutoff] is on the WEIGHTED score; null means none.
         */
        fun score(i: Int, cutoff: Double?): FieldMatch<T>? {
            val weightedFloor = cutoff ?: 0.0
            var bestField = -1
            var bestWeighted = 0.0
            var bestRaw = 0.0
            for (f in fields.indices) {
                val weight = fields[f].weight
                // The raw score this field needs for its weighted score to
                // reach the cutoff. Weight 1.0 passes the cutoff through
                // untouched (same boundary behaviour as extract*); otherwise
                // ask slightly lower and let the exact check below decide.
                val rawCutoff: Double? = when {
                    cutoff == null -> null
                    weight == 1.0 -> cutoff
                    cutoff <= 0.0 -> cutoff
                    else -> relaxedCutoff(cutoff / weight)
                }
                val p = prepared[f]
                val raw =
                    if (p != null) p.score(codePoints[f][i], rawCutoff ?: 0.0)
                    else scorers[f].score(processedQuery, texts[f][i], rawCutoff)
                val weighted = if (weight == 1.0) raw else raw * weight
                if (weighted >= weightedFloor && weighted >= floor && (bestField == -1 || weighted > bestWeighted)) {
                    bestField = f
                    bestWeighted = weighted
                    bestRaw = raw
                    if (weighted == 100.0) break
                }
            }
            return if (bestField == -1) null else FieldMatch(items[i], bestWeighted, i, bestField, bestRaw)
        }
    }
}

/**
 * Prepares a list of strings for searching. See [PreparedChoices].
 *
 * The function given here is always the [processor]: it is applied to every
 * string now and to each query later, also when it is written as a trailing
 * lambda. To search strings by a derived key that the query should NOT go
 * through, name the parameter of the keyed overload:
 * `prepareChoices(lines, keySelector = { it.substringBefore(':') })`.
 *
 * @param processor applied once to every string now, and to each query later.
 */
public fun prepareChoices(
    choices: Iterable<String>,
    processor: ((String) -> String)? = null,
): PreparedChoices<String> = PreparedChoices(choices, listOf(Field({ it })), processor)

/**
 * Prepares [choices] for searching by one key. See [PreparedChoices].
 *
 * ```kotlin
 * val menu = prepareChoices(products, { it.name }, ::searchFold)
 * menu.extractTop(query)          // on every keystroke
 * ```
 *
 * The parameters are in the order of the `extract*` functions: what to read
 * from an item, then how to clean it.
 *
 * @param keySelector reads the searchable text of an item; not applied to queries.
 * @param processor applied once to every key now, and to each query later.
 */
public fun <T> prepareChoices(
    choices: Iterable<T>,
    keySelector: (T) -> String,
    processor: ((String) -> String)? = null,
): PreparedChoices<T> = PreparedChoices(choices, listOf(Field(keySelector)), processor)

/**
 * Prepares [choices] for searching across several weighted [fields]: each
 * field is scored with its own weight (and optionally its own scorer) and an
 * item takes its best weighted field.
 *
 * Use this instead of the unweighted `keySelectors` overloads of `extract*`
 * when the fields are not equally trustworthy: a product's name against its
 * tags, a title against a description.
 *
 * ```kotlin
 * val menu = prepareChoices(products, listOf(
 *     Field({ it.name }),
 *     Field({ it.tags.joinToString(" ") }, weight = 0.85, scorer = Scorers.TokenSetRatio),
 * ), ::searchFold)
 *
 * menu.extractTop("doppio")   // FieldMatch(item, score, index, field, rawScore)
 * ```
 *
 * The cutoff of each `extract*` call applies to the weighted score, and is
 * exactly inclusive for fields whose weight is below 1.
 */
public fun <T> prepareChoices(
    choices: Iterable<T>,
    fields: List<Field<T>>,
    processor: ((String) -> String)? = null,
): PreparedChoices<T> = PreparedChoices(choices, fields, processor)
