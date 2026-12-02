package io.github.likhithsj.kmatch

/**
 * A similarity scorer on RapidFuzz's 0-100 scale.
 *
 * Implementations must return a score in `[0, 100]` and, when [scoreCutoff]
 * is non-null and the score would fall below it, return 0.0 instead. All
 * [Fuzz] scorers follow this contract; custom scorers -- including ones from
 * outside this library -- can be supplied as lambdas.
 */
public fun interface Scorer {
    public fun score(s1: String, s2: String, scoreCutoff: Double?): Double
}

/** Ready-to-use [Scorer] instances for every [Fuzz] scorer. */
public object Scorers {
    public val Ratio: Scorer = Scorer { a, b, c -> Fuzz.ratio(a, b, scoreCutoff = c) }
    public val PartialRatio: Scorer = Scorer { a, b, c -> Fuzz.partialRatio(a, b, scoreCutoff = c) }
    public val TokenSortRatio: Scorer = Scorer { a, b, c -> Fuzz.tokenSortRatio(a, b, scoreCutoff = c) }
    public val TokenSetRatio: Scorer = Scorer { a, b, c -> Fuzz.tokenSetRatio(a, b, scoreCutoff = c) }
    public val TokenRatio: Scorer = Scorer { a, b, c -> Fuzz.tokenRatio(a, b, scoreCutoff = c) }
    public val PartialTokenSortRatio: Scorer = Scorer { a, b, c -> Fuzz.partialTokenSortRatio(a, b, scoreCutoff = c) }
    public val PartialTokenSetRatio: Scorer = Scorer { a, b, c -> Fuzz.partialTokenSetRatio(a, b, scoreCutoff = c) }
    public val PartialTokenRatio: Scorer = Scorer { a, b, c -> Fuzz.partialTokenRatio(a, b, scoreCutoff = c) }
    public val WeightedRatio: Scorer = Scorer { a, b, c -> Fuzz.weightedRatio(a, b, scoreCutoff = c) }
    public val QuickRatio: Scorer = Scorer { a, b, c -> Fuzz.quickRatio(a, b, scoreCutoff = c) }

    /**
     * [Fuzz.tokenPrefixRatio] as a scorer: the query's words against the
     * beginnings of the choice's words, for search-as-you-type. The query is
     * the first argument, as in every `extract*` call. kmatch's own scorer,
     * not part of RapidFuzz; experimental.
     */
    @ExperimentalKmatchApi
    public val TokenPrefixRatio: Scorer = Scorer { a, b, c -> Fuzz.tokenPrefixRatio(a, b, scoreCutoff = c) }
}

/**
 * This scorer with an exactly inclusive cutoff: a result is kept if and only
 * if `score >= scoreCutoff`, compared as plain doubles.
 *
 * The scorers themselves follow RapidFuzz at the boundary, where
 * floating-point rounding decides: `Fuzz.ratio("aaaaa", "aaaaayy")` is
 * 83.33333333333334, yet with that very value as the cutoff both RapidFuzz and
 * kmatch return 0.0. That is the right default for parity, and the wrong
 * behaviour for "everything at least as good as this one". Wrap the scorer to
 * get the latter:
 *
 * ```kotlin
 * val best = extractOne(query, choices)!!
 * extractAll(query, choices, scorer = Scorers.WeightedRatio.inclusive(), scoreCutoff = best.score)
 * // always contains `best`
 * ```
 *
 * Scores are unchanged; only which results survive the cutoff differs, and
 * only when a score is within a hair of it. Extraction keeps its fast path
 * for wrapped built-in scorers. This is kmatch's own addition: with it, the
 * cutoff boundary no longer mirrors RapidFuzz.
 */
public fun Scorer.inclusive(): Scorer = if (this is InclusiveScorer) this else InclusiveScorer(this)

/**
 * A single extraction result: the original (unprocessed) [choice], its
 * [score], and its [index] in the input collection.
 */
public data class ExtractedResult(
    val choice: String,
    val score: Double,
    val index: Int,
)

/**
 * A single extraction result over an arbitrary item type: the original
 * [item], its [score], and its [index] in the input collection.
 */
public data class ExtractedItem<T>(
    val item: T,
    val score: Double,
    val index: Int,
)

// ---------------------------------------------------------------------------
// Generic extraction over T with a keySelector.
// ---------------------------------------------------------------------------

/**
 * Finds the best match for [query] among [choices], scoring each item's
 * [keySelector] string.
 *
 * When multiple choices tie on the best score, the first one wins (matching
 * RapidFuzz `process.extractOne`). Returns null when no choice reaches
 * [scoreCutoff].
 *
 * @param processor applied to the query and every choice key before scoring.
 * @param scoreCutoff minimum score (inclusive) for a choice to be considered.
 */
public fun <T> extractOne(
    query: String,
    choices: Iterable<T>,
    keySelector: (T) -> String,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): ExtractedItem<T>? {
    val processedQuery = if (processor != null) processor(query) else query
    val cutoff = scoreCutoff ?: 0.0
    // For built-in scorers, prepare the query once for the whole scan (code
    // points, tokens and match masks). Custom scorers see the string path.
    val prepared = prepareScorer(scorer, processedQuery.toCodePoints())
    var best: ExtractedItem<T>? = null
    var currentCutoff = scoreCutoff
    for ((index, item) in choices.withIndex()) {
        val key = keySelector(item)
        val processedChoice = if (processor != null) processor(key) else key
        val score =
            if (prepared != null) prepared.score(processedChoice.toCodePoints(), currentCutoff ?: 0.0)
            else scorer.score(processedQuery, processedChoice, currentCutoff)
        if (score >= cutoff && (best == null || score > best.score)) {
            best = ExtractedItem(item, score, index)
            currentCutoff = score
            if (score == 100.0) break
        }
    }
    return best
}

/**
 * Returns the [limit] best matches for [query] among [choices], sorted by
 * score descending; ties keep input order (matching RapidFuzz
 * `process.extract`).
 */
public fun <T> extractTop(
    query: String,
    choices: Iterable<T>,
    keySelector: (T) -> String,
    limit: Int = 5,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedItem<T>> {
    require(limit >= 0) { "limit must be >= 0, was $limit" }
    if (limit == 0) return emptyList()
    return extractSorted(query, choices, keySelector, scorer, processor, scoreCutoff).take(limit)
}

/**
 * Returns all matches reaching [scoreCutoff], sorted by score descending;
 * ties keep input order.
 */
public fun <T> extractSorted(
    query: String,
    choices: Iterable<T>,
    keySelector: (T) -> String,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedItem<T>> =
    extractAll(query, choices, keySelector, scorer, processor, scoreCutoff)
        .sortedByDescending { it.score } // stable: equal scores keep input order

/**
 * Scores every choice and returns all results reaching [scoreCutoff], in
 * input order.
 */
public fun <T> extractAll(
    query: String,
    choices: Iterable<T>,
    keySelector: (T) -> String,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedItem<T>> {
    val processedQuery = if (processor != null) processor(query) else query
    val cutoff = scoreCutoff ?: 0.0
    // For built-in scorers, prepare the query once for the whole scan (code
    // points, tokens and match masks). Custom scorers see the string path.
    val prepared = prepareScorer(scorer, processedQuery.toCodePoints())
    val results = ArrayList<ExtractedItem<T>>()
    for ((index, item) in choices.withIndex()) {
        val key = keySelector(item)
        val processedChoice = if (processor != null) processor(key) else key
        val score =
            if (prepared != null) prepared.score(processedChoice.toCodePoints(), scoreCutoff ?: 0.0)
            else scorer.score(processedQuery, processedChoice, scoreCutoff)
        if (score >= cutoff) {
            results.add(ExtractedItem(item, score, index))
        }
    }
    return results
}

// ---------------------------------------------------------------------------
// Multi-field extraction: one query, several keys per item, best field wins.
// ---------------------------------------------------------------------------

/**
 * Finds the best match for [query] among [choices], scoring each of an
 * item's [keySelectors] strings independently and taking the item's BEST
 * field score.
 *
 * Prefer this over concatenating fields into one key when the fields are
 * independent aliases for the item (display name, keywords, category name):
 * concatenation dilutes a strong hit in one short field with the length of
 * the others — `weightedRatio` in particular down-scales matches once the
 * combined key grows past 8x the query length — while per-field scoring
 * keeps "best alias wins" semantics.
 *
 * Ties keep input order; the query is prepared once and reused across every
 * field of every item. Returns null when no field of any choice reaches
 * [scoreCutoff].
 */
public fun <T> extractOne(
    query: String,
    choices: Iterable<T>,
    keySelectors: List<(T) -> String>,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): ExtractedItem<T>? {
    require(keySelectors.isNotEmpty()) { "keySelectors must not be empty" }
    val processedQuery = if (processor != null) processor(query) else query
    val cutoff = scoreCutoff ?: 0.0
    val prepared = prepareScorer(scorer, processedQuery.toCodePoints())
    var best: ExtractedItem<T>? = null
    var currentCutoff = scoreCutoff
    outer@ for ((index, item) in choices.withIndex()) {
        for (selector in keySelectors) {
            val key = selector(item)
            val processedChoice = if (processor != null) processor(key) else key
            val score =
                if (prepared != null) prepared.score(processedChoice.toCodePoints(), currentCutoff ?: 0.0)
                else scorer.score(processedQuery, processedChoice, currentCutoff)
            if (score >= cutoff && (best == null || score > best.score)) {
                best = ExtractedItem(item, score, index)
                currentCutoff = score
                if (score == 100.0) break@outer
            }
        }
    }
    return best
}

/**
 * Returns the [limit] best matches for [query] among [choices], each item
 * scored as its best [keySelectors] field (see the multi-field [extractOne]).
 * Sorted by score descending; ties keep input order.
 */
public fun <T> extractTop(
    query: String,
    choices: Iterable<T>,
    keySelectors: List<(T) -> String>,
    limit: Int = 5,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedItem<T>> {
    require(limit >= 0) { "limit must be >= 0, was $limit" }
    if (limit == 0) return emptyList()
    return extractSorted(query, choices, keySelectors, scorer, processor, scoreCutoff).take(limit)
}

/**
 * Returns every choice whose best [keySelectors] field reaches [scoreCutoff],
 * sorted by score descending; ties keep input order (see the multi-field
 * [extractOne]).
 */
public fun <T> extractSorted(
    query: String,
    choices: Iterable<T>,
    keySelectors: List<(T) -> String>,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedItem<T>> =
    extractAll(query, choices, keySelectors, scorer, processor, scoreCutoff)
        .sortedByDescending { it.score } // stable: equal scores keep input order

/**
 * Scores every choice as its best [keySelectors] field and returns all
 * results reaching [scoreCutoff], in input order (see the multi-field
 * [extractOne]).
 */
public fun <T> extractAll(
    query: String,
    choices: Iterable<T>,
    keySelectors: List<(T) -> String>,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedItem<T>> {
    require(keySelectors.isNotEmpty()) { "keySelectors must not be empty" }
    val processedQuery = if (processor != null) processor(query) else query
    val cutoff = scoreCutoff ?: 0.0
    val prepared = prepareScorer(scorer, processedQuery.toCodePoints())
    val results = ArrayList<ExtractedItem<T>>()
    for ((index, item) in choices.withIndex()) {
        // The best field's score. Starts from the first field's score, never
        // from a made-up value: a scorer that misbehaves (NaN, negative) then
        // yields that value and is filtered like in the single-key overload.
        // A NaN is replaced by any later field's score, so one bad field
        // cannot hide a good one.
        var bestScore = Double.NaN
        var first = true
        for (selector in keySelectors) {
            val key = selector(item)
            val processedChoice = if (processor != null) processor(key) else key
            val score =
                if (prepared != null) prepared.score(processedChoice.toCodePoints(), scoreCutoff ?: 0.0)
                else scorer.score(processedQuery, processedChoice, scoreCutoff)
            if (first || bestScore.isNaN() || score > bestScore) {
                first = false
                bestScore = score
                if (score == 100.0) break
            }
        }
        if (bestScore >= cutoff) {
            results.add(ExtractedItem(item, bestScore, index))
        }
    }
    return results
}

// ---------------------------------------------------------------------------
// String convenience surface, delegating to the generic functions.
// ---------------------------------------------------------------------------

private fun ExtractedItem<String>.toResult() = ExtractedResult(item, score, index)

/**
 * Finds the best match for [query] among [choices].
 *
 * When multiple choices tie on the best score, the first one wins (matching
 * RapidFuzz `process.extractOne`). Returns null when no choice reaches
 * [scoreCutoff].
 *
 * @param processor applied to the query and every choice before scoring; the
 *   returned [ExtractedResult.choice] is always the original string.
 * @param scoreCutoff minimum score (inclusive) for a choice to be considered.
 */
public fun extractOne(
    query: String,
    choices: Iterable<String>,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): ExtractedResult? =
    extractOne(query, choices, { it }, scorer, processor, scoreCutoff)?.toResult()

/**
 * Returns the [limit] best matches for [query] among [choices], sorted by
 * score descending; ties keep input order (matching RapidFuzz
 * `process.extract`).
 */
public fun extractTop(
    query: String,
    choices: Iterable<String>,
    limit: Int = 5,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedResult> =
    extractTop(query, choices, { it }, limit, scorer, processor, scoreCutoff).map { it.toResult() }

/**
 * Returns all matches reaching [scoreCutoff], sorted by score descending;
 * ties keep input order.
 */
public fun extractSorted(
    query: String,
    choices: Iterable<String>,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedResult> =
    extractSorted(query, choices, { it }, scorer, processor, scoreCutoff).map { it.toResult() }

/**
 * Scores every choice and returns all results reaching [scoreCutoff], in
 * input order.
 */
public fun extractAll(
    query: String,
    choices: Iterable<String>,
    scorer: Scorer = Scorers.WeightedRatio,
    processor: ((String) -> String)? = null,
    scoreCutoff: Double? = null,
): List<ExtractedResult> =
    extractAll(query, choices, { it }, scorer, processor, scoreCutoff).map { it.toResult() }
