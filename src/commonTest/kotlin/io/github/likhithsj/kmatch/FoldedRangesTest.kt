package io.github.likhithsj.kmatch

import kotlin.test.Test
import kotlin.test.assertEquals

class FoldedRangesTest {

    private fun highlighted(query: String, choice: String, folding: Folding): List<String> =
        matchingRanges(query, choice, folding).map { choice.substring(it.first, it.last + 1) }

    @Test
    fun rangesIndexTheOriginalStringNotTheFoldedOne() {
        assertEquals(listOf(0..4), matchingRanges("caffe", "Caffè Latte", Folding.SearchFold))
        assertEquals(listOf("Caffè"), highlighted("caffe", "Caffè Latte", Folding.SearchFold))
        // ß folds to two letters; the range still covers the one original letter.
        assertEquals(listOf("Straße"), highlighted("strasse", "Straße 12", Folding.SearchFold))
        assertEquals(listOf("Jalapeño"), highlighted("jalapeno", "Jalapeño Cheddar Bagel", Folding.SearchFold))
        assertEquals(listOf("Frappuccino"), highlighted("frappuccino", "Mocha Frappuccino® Blended", Folding.SearchFold))
    }

    @Test
    fun aRemovedAccentIsHighlightedWithItsLetter() {
        // e + U+0301 (combining acute): the fold deletes the mark.
        assertEquals(listOf("Café"), highlighted("cafe", "Café Noir", Folding.SearchFold))
    }

    @Test
    fun punctuationBetweenMatchedWordsIsPartOfTheStretch() {
        assertEquals(listOf("Bacon, Gouda"), highlighted("bacon gouda", "Bacon, Gouda & Egg", Folding.SearchFold))
        assertEquals(listOf("Bacon, Gouda"), highlighted("bacon gouda", "Bacon, Gouda & Egg", Folding.SearchFoldCompact))
        assertEquals(listOf("Hello, World"), highlighted("hello world", "Hello, World!", Folding.DefaultProcess))
    }

    @Test
    fun theAlignmentInFewestPiecesIsChosen() {
        // Both e's of "caffe latte" could take the query's e; one stretch wins.
        assertEquals(listOf("Caffe"), highlighted("caffe", "Caffe Latte", Folding.SearchFold))
        assertEquals(listOf("Latte"), highlighted("latte", "La Casa Latte", Folding.SearchFold))
        assertEquals(listOf("Iced", " Latte"), highlighted("iced latte", "Iced Caramel Latte", Folding.SearchFold))
    }

    @Test
    fun caseIsOnlyIgnoredByFoldingsThatLowercase() {
        assertEquals(listOf("Caffè"), highlighted("Caffe", "Caffè Latte", Folding.StripAccents))
        assertEquals(listOf("affè"), highlighted("caffe", "Caffè Latte", Folding.StripAccents))
        assertEquals(listOf("Caff"), highlighted("caff", "Caffè Latte", Folding.DefaultProcess))
    }

    @Test
    fun astralCharactersAndTrimmedEdges() {
        // 😀 is two chars and becomes a (trimmed) space under defaultProcess.
        assertEquals(listOf(3..7), matchingRanges("caffe", "😀 Caffè", Folding.SearchFold))
        assertEquals(listOf("Latte"), highlighted("latte", "  Latte!!  ", Folding.SearchFold))
    }

    @Test
    fun nothingToHighlight() {
        assertEquals(emptyList(), matchingRanges("xyz", "Caffè", Folding.SearchFold))
        assertEquals(emptyList(), matchingRanges("", "Caffè", Folding.SearchFold))
        assertEquals(emptyList(), matchingRanges("caffe", "", Folding.SearchFold))
        assertEquals(emptyList(), matchingRanges("!!!", "Caffè", Folding.SearchFold))
        assertEquals(emptyList(), matchingRanges("caffe", "!!!", Folding.SearchFold))
    }

    @Test
    fun everyRangeIsInsideTheChoiceAndInOrder() {
        val choices = listOf("Caffè Latte", "Straße 12", "Ｔｏｋｙｏ ﬁn ½", "שָׁלוֹם עולם", "a😀b😀c", "…—…", "İstanbul")
        val queries = listOf("caffe", "strasse", "tokyo fin", "שלום", "abc", "istanbul", "12")
        for (folding in Folding.entries) for (choice in choices) for (query in queries) {
            var previousEnd = -1
            for (r in matchingRanges(query, choice, folding)) {
                assertEquals(true, r.first > previousEnd && r.last >= r.first && r.last < choice.length, "$folding $query $choice $r")
                previousEnd = r.last
            }
        }
    }
}
