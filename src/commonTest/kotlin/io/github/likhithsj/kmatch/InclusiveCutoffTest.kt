package io.github.likhithsj.kmatch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertSame
import kotlin.test.assertTrue

class InclusiveCutoffTest {

    @Test
    fun theDefaultBoundaryFollowsRapidFuzzAndInclusiveIsExact() {
        val score = Fuzz.ratio("aaaaa", "aaaaayy")
        assertEquals(83.33333333333334, score)
        // RapidFuzz parity: its own score, fed back as the cutoff, is rejected.
        assertEquals(0.0, Scorers.Ratio.score("aaaaa", "aaaaayy", score))
        // Inclusive: kept, unchanged.
        assertEquals(score, Scorers.Ratio.inclusive().score("aaaaa", "aaaaayy", score))
        // Still a cutoff: one ulp above the score is above the score.
        assertEquals(0.0, Scorers.Ratio.inclusive().score("aaaaa", "aaaaayy", 83.33333333333336))
        assertEquals(0.0, Scorers.Ratio.inclusive().score("aaaaa", "aaaaayy", 100.5))
        // No cutoff: untouched.
        assertEquals(score, Scorers.Ratio.inclusive().score("aaaaa", "aaaaayy", null))
        assertEquals(score, Scorers.Ratio.inclusive().score("aaaaa", "aaaaayy", 0.0))
    }

    @Test
    fun everyScorerKeepsItsOwnScoreUnderInclusive() {
        val pairs = listOf(
            "aaaaa" to "aaaaayy", "abbabbaabba" to "bababa", "aaaacabaaac" to "babccb", "new york mets" to "new york meats",
            "fuzzy was a bear" to "fuzzy fuzzy was a bear", "kitten" to "sitting", "this is a test" to "this is a new test!!",
        )
        val scorers = listOf(
            Scorers.Ratio, Scorers.PartialRatio, Scorers.TokenSortRatio, Scorers.TokenSetRatio, Scorers.TokenRatio,
            Scorers.PartialTokenSortRatio, Scorers.PartialTokenSetRatio, Scorers.PartialTokenRatio,
            Scorers.WeightedRatio, Scorers.QuickRatio,
        )
        for ((a, b) in pairs) for (scorer in scorers) {
            val score = scorer.score(a, b, null)
            assertEquals(score, scorer.inclusive().score(a, b, score), "$a / $b")
        }
    }

    @Test
    fun extractionWithInclusiveAlwaysContainsTheBestMatch() {
        val choices = listOf("zzz", "aaaaayy", "bababa")
        for (scorer in listOf(Scorers.Ratio, Scorers.WeightedRatio, Scorers.PartialRatio, Scorers.TokenSortRatio)) {
            for (query in listOf("aaaaa", "abbabbaabba")) {
                val best = extractOne(query, choices, scorer)!!
                val atLeast = extractAll(query, choices, scorer.inclusive(), scoreCutoff = best.score)
                assertTrue(atLeast.any { it.index == best.index }, "$query")
                assertTrue(atLeast.all { it.score >= best.score })
            }
        }
        // The case the default boundary drops.
        val best = extractOne("aaaaa", choices, Scorers.Ratio)!!
        assertEquals(emptyList(), extractAll("aaaaa", choices, Scorers.Ratio, scoreCutoff = best.score))
        assertEquals(listOf(1), extractAll("aaaaa", choices, Scorers.Ratio.inclusive(), scoreCutoff = best.score).map { it.index })
    }

    @Test
    fun wrappedBuiltInsAndWrappedCustomScorersAgree() {
        // A wrapped preset takes extraction's prepared path, a wrapped lambda
        // the string path; the results must be the same.
        val choices = listOf("Caffè Latte", "Iced Latte", "latte", "Chocolate", "aaaaayy", "")
        val custom = Scorer { a, b, c -> Fuzz.weightedRatio(a, b, scoreCutoff = c) }
        for (query in listOf("latte", "aaaaa", "choc")) {
            for (cutoff in listOf(null, 0.0, 50.0, 85.5, 90.0)) {
                assertEquals(
                    extractAll(query, choices, custom.inclusive(), ::defaultProcess, cutoff),
                    extractAll(query, choices, Scorers.WeightedRatio.inclusive(), ::defaultProcess, cutoff),
                    "$query / $cutoff",
                )
            }
        }
    }

    @Test
    fun wrappingTwiceIsWrappingOnce() {
        val once = Scorers.WeightedRatio.inclusive()
        assertSame(once, once.inclusive())
    }
}
