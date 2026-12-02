package io.github.likhithsj.kmatch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNull

/** Expected values are `rapidfuzz.fuzz.partial_ratio_alignment` 3.14.5 outputs. */
class PartialRatioAlignmentTest {

    @Test
    fun reportsWhereTheShorterStringMatched() {
        assertEquals(ScoreAlignment(100.0, 0, 3, 2, 5), Fuzz.partialRatioAlignment("abc", "xxabcxx"))
        assertEquals(ScoreAlignment(100.0, 0, 3, 5, 8), Fuzz.partialRatioAlignment("lat", "iced latte"))
        assertEquals(ScoreAlignment(100.0, 0, 8, 4, 12), Fuzz.partialRatioAlignment("new york", "the new york times"))
        assertEquals(ScoreAlignment(75.0, 0, 8, 10, 18), Fuzz.partialRatioAlignment("capucino", "Caramel Cappuccino Grande"))
    }

    @Test
    fun rolesFollowTheArgumentsNotTheLengths() {
        // The longer string first: src is now the window, dest the whole short string.
        assertEquals(ScoreAlignment(100.0, 2, 5, 0, 3), Fuzz.partialRatioAlignment("xxabcxx", "abc"))
    }

    @Test
    fun whichOfSeveralPerfectWindowsIsReportedMatchesRapidFuzz() {
        // "abcd" occurs imperfectly at 1..4 and perfectly at 6..10.
        assertEquals(ScoreAlignment(100.0, 0, 4, 6, 10), Fuzz.partialRatioAlignment("abcd", "xbcdx abcd"))
        assertEquals(ScoreAlignment(100.0, 0, 2, 5, 7), Fuzz.partialRatioAlignment("ab", "xaxbxabx", scoreCutoff = 50.0))
        assertEquals(ScoreAlignment(66.66666666666667, 0, 2, 0, 1), Fuzz.partialRatioAlignment("ab", "ba"))
    }

    @Test
    fun emptyAndUnrelatedInputs() {
        assertEquals(ScoreAlignment(0.0, 0, 3, 0, 3), Fuzz.partialRatioAlignment("abc", "xyz"))
        assertEquals(ScoreAlignment(100.0, 0, 0, 0, 0), Fuzz.partialRatioAlignment("", ""))
        assertEquals(ScoreAlignment(0.0, 0, 0, 0, 0), Fuzz.partialRatioAlignment("", "abc"))
        assertEquals(ScoreAlignment(0.0, 0, 0, 0, 0), Fuzz.partialRatioAlignment("abc", ""))
    }

    @Test
    fun belowTheCutoffIsNull() {
        assertEquals(
            ScoreAlignment(83.33333333333334, 2, 8, 0, 6),
            Fuzz.partialRatioAlignment("abbabbaabba", "bababa", scoreCutoff = 83.33333333333334),
        )
        assertNull(Fuzz.partialRatioAlignment("abbabbaabba", "bababa", scoreCutoff = 83.33333333333336))
        assertNull(Fuzz.partialRatioAlignment("abc", "abd", scoreCutoff = 101.0))
    }

    @Test
    fun theScoreIsAlwaysPartialRatio() {
        val pairs = listOf(
            "abbabbaabba" to "bababa", "kitten" to "sitting", "a certain string" to "cetain",
            "mariners vs angels" to "los angeles angels of anaheim vs seattle mariners", "square" to "sqrare",
        )
        for ((a, b) in pairs) {
            assertEquals(Fuzz.partialRatio(a, b), Fuzz.partialRatioAlignment(a, b)!!.score, "$a / $b")
            assertEquals(Fuzz.partialRatio(b, a), Fuzz.partialRatioAlignment(b, a)!!.score, "$b / $a")
        }
    }

    @Test
    fun positionsAreCharIndicesAndFollowTheProcessor() {
        // RapidFuzz reports code points (1, 2, 0, 1); an emoji is two chars.
        assertEquals(ScoreAlignment(100.0, 1, 3, 0, 2), Fuzz.partialRatioAlignment("a😀b", "😀"))
        // With a processor, positions index the processed strings.
        val a = Fuzz.partialRatioAlignment("LATTE", "  Iced Latte!", processor = ::defaultProcess)!!
        assertEquals(100.0, a.score)
        assertEquals("latte", defaultProcess("  Iced Latte!").substring(a.destStart, a.destEnd))
    }
}
