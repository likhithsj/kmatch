package io.github.likhithsj.kmatch

import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * RapidFuzz-compatible fuzzy string scorers.
 *
 * Every function returns exactly what the corresponding `rapidfuzz.fuzz`
 * function returns (0-100 scale, `Double`), verified against golden vectors
 * generated from a pinned RapidFuzz version. Any change to an output here is a
 * breaking change by definition. The one exception is [tokenPrefixRatio],
 * which is kmatch's own, has no RapidFuzz counterpart, and is experimental.
 *
 * All scorers accept an optional [processor] applied to both inputs first
 * (pass [defaultProcess] for RapidFuzz's default preprocessing) and an
 * optional [scoreCutoff]: when the result would fall below it, 0.0 is returned
 * instead.
 */
public object Fuzz {

    /**
     * Normalized indel similarity in the range 0-100.
     *
     * Based on insertions and deletions only -- this is **not** normalized
     * Levenshtein: `ratio("myself", "me")` is 50 under indel, 33.3 under
     * Levenshtein. This matches RapidFuzz and fuzzywuzzy semantics and is the
     * single most common porting error.
     */
    public fun ratio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return ratioCps(a, b, scoreCutoff ?: 0.0)
    }

    /**
     * Searches for the optimal alignment of the shorter string within the
     * longer string and returns the [ratio] for that alignment.
     */
    public fun partialRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return partialRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /** Sorts the words in both strings and calculates the [ratio] between them. */
    public fun tokenSortRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return tokenSortRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /**
     * Compares the words in the strings based on unique and common words
     * between them using [ratio]. Returns 100 if the tokens of one string are
     * a subset of the other's, regardless of extra content in the longer one.
     */
    public fun tokenSetRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return tokenSetRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /** Maximum of [tokenSetRatio] and [tokenSortRatio]. */
    public fun tokenRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return tokenRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /** Sorts the words in both strings and calculates the [partialRatio] between them. */
    public fun partialTokenSortRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return partialTokenSortRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /**
     * Compares the words in the strings based on unique and common words
     * between them using [partialRatio].
     */
    public fun partialTokenSetRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return partialTokenSetRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /** Maximum of [partialTokenSetRatio] and [partialTokenSortRatio]. */
    public fun partialTokenRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return partialTokenRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /**
     * Weighted combination of the other ratios (RapidFuzz `WRatio`), including
     * its exact internal constants: 0.95 unbase scale, 0.9/0.6 partial scale,
     * and the 1.5 / 8.0 length-ratio thresholds.
     */
    public fun weightedRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return weightedRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    /**
     * Quick ratio (RapidFuzz `QRatio`): behaves like [ratio] except that it
     * returns 0 when either string is empty (after processing).
     */
    public fun quickRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        if (a.isEmpty() || b.isEmpty()) return 0.0
        return ratioCps(a, b, scoreCutoff ?: 0.0)
    }


    /**
     * [partialRatio] together with WHERE its best alignment sits (RapidFuzz
     * `fuzz.partial_ratio_alignment`): the stretch of the longer string that
     * the shorter one matched best.
     *
     * Bit-exact with RapidFuzz for the score and for which window is
     * reported when several tie. Positions are UTF-16 char indices into the
     * strings as scored (after [processor], when one is given), end
     * exclusive, so `s2.substring(destStart, destEnd)` is the matched part.
     * RapidFuzz reports code point indices; the two only differ for
     * astral-plane characters.
     *
     * Returns null when the score is below [scoreCutoff], as RapidFuzz
     * returns `None`.
     *
     * ```kotlin
     * Fuzz.partialRatioAlignment("lat", "iced latte")
     * // ScoreAlignment(score=100.0, srcStart=0, srcEnd=3, destStart=5, destEnd=8)
     * ```
     */
    public fun partialRatioAlignment(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): ScoreAlignment? {
        val (a, b) = preprocess(s1, s2, processor)
        val cutoff = scoreCutoff ?: 0.0
        val r = partialRatioAlignmentCps(a, b, cutoff)
        if (!(r.score >= cutoff)) return null
        val offA = charOffsets(a)
        val offB = charOffsets(b)
        return ScoreAlignment(r.score, offA[r.srcStart], offA[r.srcEnd], offB[r.destStart], offB[r.destEnd])
    }

    /**
     * How well the words of a query ([s1]) match the BEGINNINGS of words in a
     * candidate ([s2]): a scorer for search-as-you-type, where the last word
     * is usually unfinished.
     *
     * Each query word is compared (with [ratio]) to the equally long prefix
     * of every candidate word and takes its best; the result is the average
     * over the query words, weighted by their length. So:
     *
     *  - `"lat"` scores 100 against `"latte"` but 0 against `"chocolate"`,
     *    which merely contains those letters mid-word;
     *  - every query word counts: `"iced tea"` scores 100 against
     *    `"iced black tea"` and about 71 against `"iced latte"`;
     *  - typos are still tolerated: `"capu"` against `"cappuccino"` is 75.
     *
     * Like every scorer it is case-sensitive unless you pass a [processor].
     * Words are separated by any Unicode whitespace, no-break spaces included.
     *
     * Not symmetric: [s1] is the query. Returns 0 when either side has no
     * words. **This is kmatch's own scorer, not part of RapidFuzz**, and it is
     * experimental: its definition may still change.
     */
    @ExperimentalKmatchApi
    public fun tokenPrefixRatio(
        s1: String,
        s2: String,
        processor: ((String) -> String)? = null,
        scoreCutoff: Double? = null,
    ): Double {
        val (a, b) = preprocess(s1, s2, processor)
        return tokenPrefixRatioCps(a, b, scoreCutoff ?: 0.0)
    }

    private fun preprocess(
        s1: String,
        s2: String,
        processor: ((String) -> String)?,
    ): Pair<IntArray, IntArray> {
        val a = if (processor != null) processor(s1) else s1
        val b = if (processor != null) processor(s2) else s2
        return a.toCodePoints() to b.toCodePoints()
    }
}

/**
 * The result of [Fuzz.partialRatioAlignment]: the [score] and the aligned
 * stretches `s1[srcStart until srcEnd)` and `s2[destStart until destEnd)`,
 * as UTF-16 char indices.
 */
public data class ScoreAlignment(
    val score: Double,
    val srcStart: Int,
    val srcEnd: Int,
    val destStart: Int,
    val destEnd: Int,
)

/**
 * Marks API that is new and may still change in a later release, unlike the
 * rest of the library, whose API has been frozen since 1.0.0.
 */
@RequiresOptIn(
    message = "This kmatch API is experimental and may change in a future release.",
    level = RequiresOptIn.Level.WARNING,
)
@Retention(AnnotationRetention.BINARY)
@Target(AnnotationTarget.FUNCTION, AnnotationTarget.PROPERTY, AnnotationTarget.CLASS)
public annotation class ExperimentalKmatchApi

// ---------------------------------------------------------------------------
// Code-point-level implementations. These mirror RapidFuzz's fuzz module
// statement by statement; scoreCutoff is on the 0-100 scale, 0.0 deactivates.
// ---------------------------------------------------------------------------

internal fun ratioCps(a: IntArray, b: IntArray, scoreCutoff: Double): Double =
    indelNormalizedSimilarity(a, b, scoreCutoff / 100.0) * 100.0

/** `100 - 100 * dist / lensum`, or 100 for empty inputs; 0 below the cutoff. */
private fun normDistance(dist: Int, lensum: Int, scoreCutoff: Double): Double {
    val score = if (lensum > 0) 100.0 - 100.0 * dist / lensum else 100.0
    return if (score >= scoreCutoff) score else 0.0
}

/** What an unset `size_t best_dist` (SIZE_MAX) is as a double in the backend. */
private const val SIZE_MAX_AS_DOUBLE = 18446744073709551615.0

/**
 * A statement-by-statement port of rapidfuzz-cpp's
 * `fuzz_detail::partial_ratio_impl` (the C++ backend is the parity target;
 * its pure-Python fallback gates the cutoff slightly differently). Assumes
 * `0 < shorter.size <= longer.size`; [scoreCutoffIn] is on the 0-100 scale.
 *
 * Three window families, in the backend's order:
 *
 *  1. Full-length windows `longer[i until i + len1)` (only when `longer` is
 *     strictly longer). The backend does not scan them all: it evaluates
 *     the two ends of a range and bisects, skipping a range once the best it
 *     could contain (adjacent windows differ by at most 2 in distance)
 *     cannot beat the best found. The resulting score is gated **on the
 *     0-100 scale** (`score >= score_cutoff`).
 *  2. Windows hanging off the start, `longer[0 until i)`.
 *  3. Windows hanging off the end, `longer[i until len2)`.
 *     Both are gated **on the 0-1 scale** (`norm_sim >= score_cutoff / 100`).
 *
 * The two scales disagree by one ulp for some scores, so which one applies is
 * observable when a cutoff sits exactly on (or one ulp off) the true score.
 * And the order windows are visited in decides which of several equally good
 * windows is reported, which [Fuzz.partialRatioAlignment] exposes. Hence the
 * literal port, bisection order included, rather than a simpler scan.
 *
 * When [dest] is non-null it receives the reported window of `longer` as
 * `[start, end)` in code points.
 */
private fun partialRatioImpl(
    shorter: IntArray,
    longer: IntArray,
    scoreCutoffIn: Double,
    // Match masks are built once and reused for every window; callers
    // scanning a collection can pass a prebuilt pattern for the query side.
    pattern: IndelPattern = IndelPattern(shorter),
    dest: IntArray? = null,
): Double {
    val len1 = shorter.size
    val len2 = longer.size
    if (dest != null) {
        dest[0] = 0
        dest[1] = len1
    }
    if (len1 == 0) return 0.0

    var scoreCutoff = scoreCutoffIn
    var best = 0.0

    // 1. Full-length windows, by bisection.
    if (len2 > len1) {
        val maximum = 2 * len1
        // NormSim_to_NormDist(score_cutoff / 100): std::min(1.0, 1 - x + 1e-5).
        val slack = 1.0 - scoreCutoff / 100.0 + 0.00001
        val normCutoff = if (slack < 1.0) slack else 1.0
        var cutoffDist = ceil(maximum * normCutoff).toInt()
        var bestDist = -1 // unset; SIZE_MAX in the backend

        val count = len2 - len1
        val scores = IntArray(count) { -1 } // -1: window not evaluated yet
        var windows = IntArray(8) // flattened (first, second) pairs
        var newWindows = IntArray(8)
        windows[0] = 0
        windows[1] = count - 1
        var windowCount = 1

        while (windowCount > 0) {
            var newCount = 0
            for (w in 0 until windowCount) {
                val first = windows[2 * w]
                val second = windows[2 * w + 1]

                if (scores[first] == -1) {
                    val d = maximum - 2 * pattern.lcs(longer, first, first + len1)
                    scores[first] = d
                    if (d < cutoffDist) {
                        cutoffDist = d
                        bestDist = d
                        if (dest != null) {
                            dest[0] = first
                            dest[1] = first + len1
                        }
                        if (d == 0) return 100.0
                    }
                }
                if (scores[second] == -1) {
                    val d = maximum - 2 * pattern.lcs(longer, second, second + len1)
                    scores[second] = d
                    if (d < cutoffDist) {
                        cutoffDist = d
                        bestDist = d
                        if (dest != null) {
                            dest[0] = second
                            dest[1] = second + len1
                        }
                        if (d == 0) return 100.0
                    }
                }

                val cellDiff = second - first
                if (cellDiff == 1) continue

                // The minimum distance possible strictly between the two ends.
                val knownEdits = abs(scores[first] - scores[second])
                // Half of the cells not needed for knownEdits can improve it.
                val maxImprovement = (cellDiff - knownEdits / 2) / 2 * 2
                val minScore = min(scores[first], scores[second]) - maxImprovement
                if (minScore < cutoffDist) {
                    val center = cellDiff / 2
                    if (2 * newCount + 4 > newWindows.size) newWindows = newWindows.copyOf(newWindows.size * 2)
                    newWindows[2 * newCount] = first
                    newWindows[2 * newCount + 1] = first + center
                    newWindows[2 * newCount + 2] = first + center
                    newWindows[2 * newCount + 3] = second
                    newCount += 2
                }
            }
            val swap = windows
            windows = newWindows
            newWindows = swap
            windowCount = newCount
        }

        var score = 1.0 - (if (bestDist >= 0) bestDist.toDouble() else SIZE_MAX_AS_DOUBLE) / maximum
        score *= 100.0
        if (score >= scoreCutoff) {
            scoreCutoff = score
            best = score
        }
    }

    // 2. Windows hanging off the start: longer[0 until i).
    for (i in 1 until len1) {
        if (longer[i - 1] !in pattern) continue
        val score = indelNormalizedSimilarity(pattern, longer, 0, i, scoreCutoff / 100.0) * 100.0
        if (score > best) {
            best = score
            scoreCutoff = score
            if (dest != null) {
                dest[0] = 0
                dest[1] = i
            }
            if (score == 100.0) return 100.0
        }
    }

    // 3. Windows hanging off the end: longer[i until len2).
    for (i in len2 - len1 until len2) {
        if (longer[i] !in pattern) continue
        val score = indelNormalizedSimilarity(pattern, longer, i, len2, scoreCutoff / 100.0) * 100.0
        if (score > best) {
            best = score
            scoreCutoff = score
            if (dest != null) {
                dest[0] = i
                dest[1] = len2
            }
            if (score == 100.0) return 100.0
        }
    }

    return best
}

internal fun partialRatioCps(a: IntArray, b: IntArray, scoreCutoffIn: Double): Double {
    // RapidFuzz's C++ backend guards every scorer with early-exit paths:
    // a cutoff above 100 can never be met, and the early returns below
    // would otherwise bypass it.
    if (scoreCutoffIn > 100.0) return 0.0
    if (a.isEmpty() || b.isEmpty()) return if (a.size == b.size) 100.0 else 0.0

    val len1 = a.size
    val len2 = b.size
    val shorter = if (len1 <= len2) a else b
    val longer = if (len1 <= len2) b else a

    var scoreCutoff = scoreCutoffIn
    var res = partialRatioImpl(shorter, longer, scoreCutoff)
    if (res != 100.0 && len1 == len2) {
        scoreCutoff = max(scoreCutoff, res)
        val res2 = partialRatioImpl(longer, shorter, scoreCutoff)
        if (res2 > res) res = res2
    }

    // No final `res < cutoff` check: like the backend, every score that got
    // here already passed the gate of the window that produced it.
    return res
}

/** Score and aligned windows, in code points. */
internal class PartialAlignment(
    val score: Double,
    val srcStart: Int,
    val srcEnd: Int,
    val destStart: Int,
    val destEnd: Int,
)

/** rapidfuzz-cpp `fuzz::partial_ratio_alignment`. */
internal fun partialRatioAlignmentCps(a: IntArray, b: IntArray, scoreCutoffIn: Double): PartialAlignment {
    val len1 = a.size
    val len2 = b.size
    if (len1 > len2) {
        val r = partialRatioAlignmentCps(b, a, scoreCutoffIn)
        return PartialAlignment(r.score, r.destStart, r.destEnd, r.srcStart, r.srcEnd)
    }
    if (scoreCutoffIn > 100.0) return PartialAlignment(0.0, 0, len1, 0, len1)
    if (len1 == 0 || len2 == 0) return PartialAlignment(if (len1 == len2) 100.0 else 0.0, 0, len1, 0, len1)

    var scoreCutoff = scoreCutoffIn
    val dest = IntArray(2)
    val score = partialRatioImpl(a, b, scoreCutoff, dest = dest)
    if (score != 100.0 && len1 == len2) {
        scoreCutoff = max(scoreCutoff, score)
        val dest2 = IntArray(2)
        val score2 = partialRatioImpl(b, a, scoreCutoff, dest = dest2)
        // The roles were swapped for the second pass: swap them back.
        if (score2 > score) return PartialAlignment(score2, dest2[0], dest2[1], 0, len2)
    }
    return PartialAlignment(score, 0, len1, dest[0], dest[1])
}

/**
 * [partialRatioCps] with prebuilt match masks for [q] (the query side).
 * Reuse only applies while the query is the shorter side; other shapes fall
 * back to the regular computation, keeping semantics identical.
 */
internal fun partialRatioCpsCached(
    qPattern: IndelPattern,
    q: IntArray,
    c: IntArray,
    scoreCutoffIn: Double,
): Double {
    if (scoreCutoffIn > 100.0) return 0.0
    if (q.isEmpty() || c.isEmpty()) return if (q.size == c.size) 100.0 else 0.0
    if (q.size > c.size) return partialRatioCps(q, c, scoreCutoffIn)

    var scoreCutoff = scoreCutoffIn
    var res = partialRatioImpl(q, c, scoreCutoff, qPattern)
    if (res != 100.0 && q.size == c.size) {
        scoreCutoff = max(scoreCutoff, res)
        val res2 = partialRatioImpl(c, q, scoreCutoff)
        if (res2 > res) res = res2
    }
    return res
}

// --- tokenization ----------------------------------------------------------

/**
 * Splits on the tokenizer's separator table, dropping empty tokens.
 *
 * RapidFuzz's C++ tokenizer picks its separator table by the string's storage
 * width: a string made only of code points up to U+00FF (a 1-byte Python
 * string) does NOT split on NEL (U+0085) or NBSP (U+00A0), while a string
 * containing any code point above U+00FF does. The width is a property of
 * each input string on its own, so it is decided here per call.
 */
internal fun splitTokens(cps: IntArray): List<List<Int>> {
    var wide = false
    for (cp in cps) {
        if (cp > 0xFF) {
            wide = true
            break
        }
    }
    return splitTokens(cps, wide)
}

/**
 * Tokens for kmatch's own scorers, which have no parity to keep: every
 * separator counts, NEL and NBSP included, whatever else is in the string.
 */
internal fun splitTokensOnAnyWhitespace(cps: IntArray): List<List<Int>> = splitTokens(cps, wide = true)

private fun splitTokens(cps: IntArray, wide: Boolean): List<List<Int>> {
    val tokens = ArrayList<List<Int>>()
    var current: ArrayList<Int>? = null
    for (cp in cps) {
        if (isSpaceCodePoint(cp, wide)) {
            if (current != null) {
                tokens.add(current)
                current = null
            }
        } else {
            (current ?: ArrayList<Int>().also { current = it }).add(cp)
        }
    }
    if (current != null) tokens.add(current)
    return tokens
}

private val TOKEN_COMPARATOR: Comparator<List<Int>> = Comparator { x, y ->
    val n = minOf(x.size, y.size)
    for (i in 0 until n) {
        if (x[i] != y[i]) return@Comparator x[i].compareTo(y[i])
    }
    x.size.compareTo(y.size)
}

/** Joins tokens with a single space (U+0020). */
private fun joinTokens(tokens: Collection<List<Int>>): IntArray {
    if (tokens.isEmpty()) return IntArray(0)
    var size = tokens.size - 1
    for (t in tokens) size += t.size
    val out = IntArray(size)
    var n = 0
    for (t in tokens) {
        if (n > 0) out[n++] = 0x20
        for (cp in t) out[n++] = cp
    }
    return out
}

internal fun sortJoin(tokens: Collection<List<Int>>): IntArray =
    joinTokens(tokens.sortedWith(TOKEN_COMPARATOR))

/** Length of the joined form without materializing it. */
private fun joinedLength(tokens: Collection<List<Int>>): Int {
    if (tokens.isEmpty()) return 0
    var size = tokens.size - 1
    for (t in tokens) size += t.size
    return size
}

/**
 * Everything the scorers derive from ONE side of a comparison, computed once:
 * its code points, tokens, sorted-and-joined form, and the match masks for
 * both forms. Extraction builds one for the query and reuses it for every
 * choice, so nothing about the query is recomputed per choice.
 *
 * Holds [IndelPattern]s, which reuse a scratch buffer: not thread-safe, and
 * meant to live for one scan.
 */
internal class PreparedQuery(val cps: IntArray) {
    val pattern: IndelPattern by lazy(LazyThreadSafetyMode.NONE) { IndelPattern(cps) }
    val tokens: List<List<Int>> by lazy(LazyThreadSafetyMode.NONE) { splitTokens(cps) }
    val tokenSet: Set<List<Int>> by lazy(LazyThreadSafetyMode.NONE) { tokens.toSet() }
    val sorted: IntArray by lazy(LazyThreadSafetyMode.NONE) { sortJoin(tokens) }
    val sortedPattern: IndelPattern by lazy(LazyThreadSafetyMode.NONE) { IndelPattern(sorted) }
}

// --- token scorers ---------------------------------------------------------

internal fun tokenSortRatioCps(a: IntArray, b: IntArray, scoreCutoff: Double): Double =
    ratioCps(sortJoin(splitTokens(a)), sortJoin(splitTokens(b)), scoreCutoff)

internal fun tokenSetRatioCps(a: IntArray, b: IntArray, scoreCutoff: Double): Double {
    // RapidFuzz's C++ backend guards every scorer with early-exit paths:
    // a cutoff above 100 can never be met, and the early returns below
    // would otherwise bypass it.
    if (scoreCutoff > 100.0) return 0.0
    return tokenSetRatioTokens(splitTokens(a).toSet(), splitTokens(b).toSet(), scoreCutoff)
}

/** [tokenSetRatioCps] on already-split token sets. Assumes cutoff <= 100. */
internal fun tokenSetRatioTokens(
    tokensA: Set<List<Int>>,
    tokensB: Set<List<Int>>,
    scoreCutoff: Double,
): Double {
    // FuzzyWuzzy compatibility: empty token sets score 0.
    if (tokensA.isEmpty() || tokensB.isEmpty()) return 0.0

    val intersect = tokensA intersect tokensB
    val diffAb = tokensA subtract tokensB
    val diffBa = tokensB subtract tokensA

    // One sentence's tokens are a subset of the other's.
    if (intersect.isNotEmpty() && (diffAb.isEmpty() || diffBa.isEmpty())) return 100.0

    val diffAbJoined = sortJoin(diffAb)
    val diffBaJoined = sortJoin(diffBa)

    val abLen = diffAbJoined.size
    val baLen = diffBaJoined.size
    val sectLen = joinedLength(intersect)

    // String lengths of sect+ab <-> sect and sect+ba <-> sect.
    val sectAbLen = sectLen + (if (sectLen != 0) 1 else 0) + abLen
    val sectBaLen = sectLen + (if (sectLen != 0) 1 else 0) + baLen

    var result = 0.0
    val cutoffDistance = ceil((sectAbLen + sectBaLen) * (1.0 - scoreCutoff / 100.0)).toInt()
    val dist = indelDistance(diffAbJoined, diffBaJoined, cutoffDistance)
    if (dist <= cutoffDistance) {
        result = normDistance(dist, sectAbLen + sectBaLen, scoreCutoff)
    }

    // Exit early since the other ratios are 0.
    if (sectLen == 0) return result

    // The distances sect+ab <-> sect and sect+ba <-> sect follow directly from
    // the length difference, since sect is a prefix of both sides.
    val sectAbRatio = normDistance(1 + abLen, sectLen + sectAbLen, scoreCutoff)
    val sectBaRatio = normDistance(1 + baLen, sectLen + sectBaLen, scoreCutoff)

    return maxOf(result, sectAbRatio, sectBaRatio)
}

internal fun tokenRatioCps(a: IntArray, b: IntArray, scoreCutoff: Double): Double =
    max(tokenSetRatioCps(a, b, scoreCutoff), tokenSortRatioCps(a, b, scoreCutoff))

internal fun partialTokenSortRatioCps(a: IntArray, b: IntArray, scoreCutoff: Double): Double =
    partialRatioCps(sortJoin(splitTokens(a)), sortJoin(splitTokens(b)), scoreCutoff)

internal fun partialTokenSetRatioCps(a: IntArray, b: IntArray, scoreCutoff: Double): Double {
    // RapidFuzz's C++ backend guards every scorer with early-exit paths:
    // a cutoff above 100 can never be met, and the early returns below
    // would otherwise bypass it.
    if (scoreCutoff > 100.0) return 0.0
    return partialTokenSetRatioTokens(splitTokens(a).toSet(), splitTokens(b).toSet(), scoreCutoff)
}

/** [partialTokenSetRatioCps] on already-split token sets. Assumes cutoff <= 100. */
internal fun partialTokenSetRatioTokens(
    tokensA: Set<List<Int>>,
    tokensB: Set<List<Int>>,
    scoreCutoff: Double,
): Double {
    // FuzzyWuzzy compatibility: empty token sets score 0.
    if (tokensA.isEmpty() || tokensB.isEmpty()) return 0.0

    // Exit early when there is a common word in both sequences.
    if ((tokensA intersect tokensB).isNotEmpty()) return 100.0

    return partialRatioCps(sortJoin(tokensA subtract tokensB), sortJoin(tokensB subtract tokensA), scoreCutoff)
}

internal fun partialTokenRatioCps(a: IntArray, b: IntArray, scoreCutoffIn: Double): Double {
    // RapidFuzz's C++ backend guards every scorer with early-exit paths:
    // a cutoff above 100 can never be met, and the early returns below
    // would otherwise bypass it.
    if (scoreCutoffIn > 100.0) return 0.0
    var scoreCutoff = scoreCutoffIn
    val tokensSplitA = splitTokens(a)
    val tokensSplitB = splitTokens(b)
    val tokensA = tokensSplitA.toSet()
    val tokensB = tokensSplitB.toSet()

    // Exit early when there is a common word in both sequences.
    if ((tokensA intersect tokensB).isNotEmpty()) return 100.0

    val diffAb = tokensA subtract tokensB
    val diffBa = tokensB subtract tokensA

    val result = partialRatioCps(sortJoin(tokensSplitA), sortJoin(tokensSplitB), scoreCutoff)

    // Do not calculate the same partial_ratio twice.
    if (tokensSplitA.size == diffAb.size && tokensSplitB.size == diffBa.size) {
        return result
    }

    scoreCutoff = max(scoreCutoff, result)
    return max(result, partialRatioCps(sortJoin(diffAb), sortJoin(diffBa), scoreCutoff))
}

internal fun weightedRatioCps(a: IntArray, b: IntArray, scoreCutoffIn: Double): Double {
    // RapidFuzz's C++ backend guards every scorer with early-exit paths:
    // a cutoff above 100 can never be met, and the early returns below
    // would otherwise bypass it.
    if (scoreCutoffIn > 100.0) return 0.0
    val UNBASE_SCALE = 0.95

    // FuzzyWuzzy compatibility: empty strings score 0.
    if (a.isEmpty() || b.isEmpty()) return 0.0

    var scoreCutoff = scoreCutoffIn
    val len1 = a.size
    val len2 = b.size
    val lenRatio = if (len1 > len2) len1.toDouble() / len2 else len2.toDouble() / len1

    var endRatio = ratioCps(a, b, scoreCutoff)

    if (lenRatio < 1.5) {
        scoreCutoff = max(scoreCutoff, endRatio) / UNBASE_SCALE
        return max(endRatio, tokenRatioCps(a, b, scoreCutoff) * UNBASE_SCALE)
    }

    val PARTIAL_SCALE = if (lenRatio <= 8.0) 0.9 else 0.6
    scoreCutoff = max(scoreCutoff, endRatio) / PARTIAL_SCALE
    endRatio = max(endRatio, partialRatioCps(a, b, scoreCutoff) * PARTIAL_SCALE)

    scoreCutoff = max(scoreCutoff, endRatio) / UNBASE_SCALE
    return max(endRatio, partialTokenRatioCps(a, b, scoreCutoff) * UNBASE_SCALE * PARTIAL_SCALE)
}

// --- the same scorers with one side prepared -------------------------------
//
// Each function below is the function of the same name above with `a`
// replaced by a PreparedQuery: the same statements in the same order, with
// the query-side tokens, joined forms and match masks taken from the prepared
// object instead of being recomputed. Results are identical by construction,
// and the differential fuzzer checks them through extraction.

internal fun ratioPrepared(q: PreparedQuery, b: IntArray, scoreCutoff: Double): Double =
    indelNormalizedSimilarity(q.pattern, b, 0, b.size, scoreCutoff / 100.0) * 100.0

internal fun tokenSortRatioPrepared(q: PreparedQuery, tokensSplitB: List<List<Int>>, scoreCutoff: Double): Double {
    val sortedB = sortJoin(tokensSplitB)
    return indelNormalizedSimilarity(q.sortedPattern, sortedB, 0, sortedB.size, scoreCutoff / 100.0) * 100.0
}

internal fun tokenSetRatioPrepared(q: PreparedQuery, b: IntArray, scoreCutoff: Double): Double {
    if (scoreCutoff > 100.0) return 0.0
    return tokenSetRatioTokens(q.tokenSet, splitTokens(b).toSet(), scoreCutoff)
}

internal fun tokenRatioPrepared(q: PreparedQuery, b: IntArray, scoreCutoff: Double): Double {
    val tokensSplitB = splitTokens(b)
    val set = if (scoreCutoff > 100.0) 0.0 else tokenSetRatioTokens(q.tokenSet, tokensSplitB.toSet(), scoreCutoff)
    return max(set, tokenSortRatioPrepared(q, tokensSplitB, scoreCutoff))
}

internal fun partialTokenSetRatioPrepared(q: PreparedQuery, b: IntArray, scoreCutoff: Double): Double {
    if (scoreCutoff > 100.0) return 0.0
    return partialTokenSetRatioTokens(q.tokenSet, splitTokens(b).toSet(), scoreCutoff)
}

internal fun partialTokenRatioPrepared(q: PreparedQuery, b: IntArray, scoreCutoffIn: Double): Double {
    if (scoreCutoffIn > 100.0) return 0.0
    var scoreCutoff = scoreCutoffIn
    val tokensSplitB = splitTokens(b)
    val tokensB = tokensSplitB.toSet()

    // Exit early when there is a common word in both sequences.
    if ((q.tokenSet intersect tokensB).isNotEmpty()) return 100.0

    val diffAb = q.tokenSet subtract tokensB
    val diffBa = tokensB subtract q.tokenSet

    val result = partialRatioCpsCached(q.sortedPattern, q.sorted, sortJoin(tokensSplitB), scoreCutoff)

    // Do not calculate the same partial_ratio twice.
    if (q.tokens.size == diffAb.size && tokensSplitB.size == diffBa.size) {
        return result
    }

    scoreCutoff = max(scoreCutoff, result)
    return max(result, partialRatioCps(sortJoin(diffAb), sortJoin(diffBa), scoreCutoff))
}

internal fun weightedRatioPrepared(q: PreparedQuery, b: IntArray, scoreCutoffIn: Double): Double {
    if (scoreCutoffIn > 100.0) return 0.0
    val UNBASE_SCALE = 0.95

    // FuzzyWuzzy compatibility: empty strings score 0.
    if (q.cps.isEmpty() || b.isEmpty()) return 0.0

    var scoreCutoff = scoreCutoffIn
    val len1 = q.cps.size
    val len2 = b.size
    val lenRatio = if (len1 > len2) len1.toDouble() / len2 else len2.toDouble() / len1

    var endRatio = ratioPrepared(q, b, scoreCutoff)

    if (lenRatio < 1.5) {
        scoreCutoff = max(scoreCutoff, endRatio) / UNBASE_SCALE
        return max(endRatio, tokenRatioPrepared(q, b, scoreCutoff) * UNBASE_SCALE)
    }

    val PARTIAL_SCALE = if (lenRatio <= 8.0) 0.9 else 0.6
    scoreCutoff = max(scoreCutoff, endRatio) / PARTIAL_SCALE
    endRatio = max(endRatio, partialRatioCpsCached(q.pattern, q.cps, b, scoreCutoff) * PARTIAL_SCALE)

    scoreCutoff = max(scoreCutoff, endRatio) / UNBASE_SCALE
    return max(endRatio, partialTokenRatioPrepared(q, b, scoreCutoff) * UNBASE_SCALE * PARTIAL_SCALE)
}

// --- kmatch's own scorers (not RapidFuzz) ----------------------------------

/** See [Fuzz.tokenPrefixRatio]. [q] is the query side. */
internal fun tokenPrefixRatioCps(q: IntArray, c: IntArray, scoreCutoff: Double): Double {
    if (scoreCutoff > 100.0) return 0.0
    val queryTokens = splitTokensOnAnyWhitespace(q)
    val choiceTokens = splitTokensOnAnyWhitespace(c)
    if (queryTokens.isEmpty() || choiceTokens.isEmpty()) return 0.0

    val choice = Array(choiceTokens.size) { choiceTokens[it].toIntArray() }
    var weighted = 0.0
    var totalLength = 0
    for (token in queryTokens) {
        val qt = token.toIntArray()
        val pattern = IndelPattern(qt)
        var bestForToken = 0.0
        for (ct in choice) {
            // The query word against the equally long beginning of this word.
            val prefix = min(ct.size, qt.size)
            val score = indelNormalizedSimilarity(pattern, ct, 0, prefix) * 100.0
            if (score > bestForToken) {
                bestForToken = score
                if (score == 100.0) break
            }
        }
        // One query word (the usual case while typing): its score, exactly,
        // without a multiply-and-divide round trip.
        if (queryTokens.size == 1) {
            return if (bestForToken >= scoreCutoff) bestForToken else 0.0
        }
        weighted += bestForToken * qt.size
        totalLength += qt.size
    }
    val score = weighted / totalLength
    return if (score >= scoreCutoff) score else 0.0
}
