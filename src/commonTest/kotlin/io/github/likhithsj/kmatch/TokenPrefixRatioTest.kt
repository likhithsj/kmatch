package io.github.likhithsj.kmatch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

@OptIn(ExperimentalKmatchApi::class)
class TokenPrefixRatioTest {

    @Test
    fun aQueryWordMatchesTheBeginningOfAWordNotItsMiddle() {
        assertEquals(100.0, Fuzz.tokenPrefixRatio("lat", "latte"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("lat", "iced latte"))
        // "chocolate" contains l-a-t, but no word of it starts that way.
        assertEquals(0.0, Fuzz.tokenPrefixRatio("lat", "chocolate"))
        // partialRatio cannot tell them apart.
        assertEquals(100.0, Fuzz.partialRatio("lat", "chocolate"))
        assertEquals(100.0, Fuzz.partialRatio("lat", "latte"))
    }

    @Test
    fun everyQueryWordCounts() {
        assertEquals(100.0, Fuzz.tokenPrefixRatio("iced tea", "iced black tea"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("tea iced", "iced black tea"))
        // "iced" matches fully (4 letters), "tea" only a third against "ice" / "lat".
        val expected = (100.0 * 4 + Fuzz.ratio("tea", "lat") * 3) / 7
        assertEquals(expected, Fuzz.tokenPrefixRatio("iced tea", "iced latte"))
        assertTrue(expected > 71.0 && expected < 72.0)
    }

    @Test
    fun typosAreStillTolerated() {
        assertEquals(75.0, Fuzz.tokenPrefixRatio("capu", "cappuccino"))
        assertEquals(Fuzz.ratio("capucino", "cappucci"), Fuzz.tokenPrefixRatio("capucino", "cappuccino"))
        // A query word longer than the candidate word is compared with all of it.
        assertEquals(Fuzz.ratio("lattes", "latte"), Fuzz.tokenPrefixRatio("lattes", "latte"))
    }

    @Test
    fun emptySidesProcessorAndCutoff() {
        assertEquals(0.0, Fuzz.tokenPrefixRatio("", "latte"))
        assertEquals(0.0, Fuzz.tokenPrefixRatio("lat", ""))
        assertEquals(0.0, Fuzz.tokenPrefixRatio("   ", "latte"))
        assertEquals(0.0, Fuzz.tokenPrefixRatio("LAT", "latte"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("LAT", "Caffè Latte", processor = ::searchFold))
        assertEquals(75.0, Fuzz.tokenPrefixRatio("capu", "cappuccino", scoreCutoff = 75.0))
        assertEquals(0.0, Fuzz.tokenPrefixRatio("capu", "cappuccino", scoreCutoff = 75.1))
        assertEquals(0.0, Fuzz.tokenPrefixRatio("lat", "latte", scoreCutoff = 100.5))
    }

    @Test
    fun worksAsAnExtractionScorer() {
        val menu = listOf("Chocolate Croissant", "Caffè Latte", "Iced Latte", "Flat White", "Plate")
        val hits = extractSorted("lat", menu, scorer = Scorers.TokenPrefixRatio, processor = ::searchFold, scoreCutoff = 90.0)
        assertEquals(listOf("Caffè Latte", "Iced Latte"), hits.map { it.choice })
        // The default scorer ranks the mid-word matches level with them.
        assertEquals(
            Fuzz.weightedRatio("lat", "chocolate croissant"),
            Fuzz.weightedRatio("lat", "caffe latte"),
        )
    }

    @Test
    fun anyWhitespaceSeparatesWordsWhateverElseIsInTheString() {
        // The RapidFuzz token scorers split on a no-break space only in strings
        // holding a code point above U+00FF; this scorer always does.
        assertEquals(100.0, Fuzz.tokenPrefixRatio("tea", "iced\u00A0tea"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("tea", "iced\u00A0tea \u2615"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("iced\u00A0tea", "tea, iced"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("tea", "iced\u0085tea"))
    }
}
