package io.github.likhithsj.kmatch

/*
 * Per-query preparation for the built-in scorers, used by the extraction
 * functions: everything a scorer derives from the query (code points, tokens,
 * the sorted-and-joined form, and the match masks for both forms) is computed
 * once and reused across the entire collection scan.
 *
 * Scores are unchanged -- this is purely a caching layer over the same
 * code-point implementations the public Fuzz wrappers call.
 */

/** A scorer specialized to one prepared query; not thread-safe. */
internal fun interface PreparedScorer {
    /** [scoreCutoff] on the 0-100 scale; 0.0 deactivates it. */
    fun score(choice: IntArray, scoreCutoff: Double): Double
}

/**
 * Returns a [PreparedScorer] for [query] when [scorer] is one of the built-in
 * [Scorers] instances (or one of them wrapped by [inclusive]), or null for
 * custom scorers, which only see strings.
 */
internal fun prepareScorer(scorer: Scorer, query: IntArray): PreparedScorer? {
    if (scorer is InclusiveScorer) {
        val base = prepareScorer(scorer.base, query) ?: return null
        return PreparedScorer { c, cutoff ->
            if (cutoff <= 0.0) {
                base.score(c, cutoff)
            } else {
                val score = base.score(c, relaxedCutoff(cutoff))
                if (score >= cutoff) score else 0.0
            }
        }
    }
    val q = PreparedQuery(query)
    return when {
        // The single-comparison scorers capture their one mask directly, so
        // the per-choice call is the bit-parallel comparison and nothing else.
        scorer === Scorers.Ratio -> {
            val pattern = q.pattern
            PreparedScorer { c, cutoff -> indelNormalizedSimilarity(pattern, c, 0, c.size, cutoff / 100.0) * 100.0 }
        }
        scorer === Scorers.QuickRatio -> {
            val pattern = q.pattern
            PreparedScorer { c, cutoff ->
                if (query.isEmpty() || c.isEmpty()) 0.0
                else indelNormalizedSimilarity(pattern, c, 0, c.size, cutoff / 100.0) * 100.0
            }
        }
        scorer === Scorers.TokenSortRatio -> {
            val pattern = q.sortedPattern
            PreparedScorer { c, cutoff ->
                val cSorted = sortJoin(splitTokens(c))
                indelNormalizedSimilarity(pattern, cSorted, 0, cSorted.size, cutoff / 100.0) * 100.0
            }
        }
        scorer === Scorers.PartialRatio -> {
            val pattern = q.pattern
            PreparedScorer { c, cutoff -> partialRatioCpsCached(pattern, query, c, cutoff) }
        }
        scorer === Scorers.PartialTokenSortRatio -> {
            val sorted = q.sorted
            val pattern = q.sortedPattern
            PreparedScorer { c, cutoff -> partialRatioCpsCached(pattern, sorted, sortJoin(splitTokens(c)), cutoff) }
        }
        scorer === Scorers.TokenSetRatio -> PreparedScorer { c, cutoff -> tokenSetRatioPrepared(q, c, cutoff) }
        scorer === Scorers.TokenRatio -> PreparedScorer { c, cutoff -> tokenRatioPrepared(q, c, cutoff) }
        scorer === Scorers.PartialTokenSetRatio -> PreparedScorer { c, cutoff ->
            partialTokenSetRatioPrepared(q, c, cutoff)
        }
        scorer === Scorers.PartialTokenRatio -> PreparedScorer { c, cutoff ->
            partialTokenRatioPrepared(q, c, cutoff)
        }
        scorer === Scorers.WeightedRatio -> PreparedScorer { c, cutoff -> weightedRatioPrepared(q, c, cutoff) }
        else -> null
    }
}

// ---------------------------------------------------------------------------
// Inclusive cutoffs.
// ---------------------------------------------------------------------------

/**
 * How far below the requested cutoff the wrapped scorer is asked to go. The
 * scorers' own boundary behaviour differs from an exact `>=` by a few ulps
 * (at most ~1e-13 on the 0-100 scale, more through weightedRatio's chained
 * divisions); 1e-9 is far outside that and far below any score difference
 * two different inputs can have.
 */
private const val CUTOFF_SLACK = 1e-9

internal fun relaxedCutoff(cutoff: Double): Double = cutoff - CUTOFF_SLACK

/** See [inclusive]. */
internal class InclusiveScorer(val base: Scorer) : Scorer {
    override fun score(s1: String, s2: String, scoreCutoff: Double?): Double {
        if (scoreCutoff == null || scoreCutoff <= 0.0) return base.score(s1, s2, scoreCutoff)
        val score = base.score(s1, s2, relaxedCutoff(scoreCutoff))
        return if (score >= scoreCutoff) score else 0.0
    }
}
