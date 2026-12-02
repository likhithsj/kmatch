package io.github.likhithsj.kmatch

import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every snippet in README.md that states a result, written exactly as the
 * README writes it. If one of these stops compiling or changes its answer,
 * the README is wrong: fix both together.
 */
class ReadmeSnippetsTest {

    private data class City(val name: String, val population: Int)
    private data class Product(val name: String, val keywords: List<String>)

    @Test
    fun scorers() {
        assertEquals(96.55172413793103, Fuzz.ratio("this is a test", "this is a test!"))
        assertEquals(100.0, Fuzz.partialRatio("this is a test", "this is a test!"))
        assertEquals(100.0, Fuzz.tokenSortRatio("fuzzy wuzzy was a bear", "wuzzy fuzzy was a bear"))
        assertEquals(100.0, Fuzz.tokenSetRatio("fuzzy was a bear but not a dog", "fuzzy was a bear"))
        assertEquals(100.0, Fuzz.ratio("Test String!", "test string", processor = ::defaultProcess))
        assertEquals(0.0, Fuzz.ratio("hello world", "hello world!", scoreCutoff = 99.0))
        assertEquals(50.0, Fuzz.ratio("myself", "me"))
    }

    @Test
    fun cutoffBoundaryFollowsRapidFuzz() {
        // The README's warning: a score fed back as the cutoff is NOT
        // guaranteed to survive. RapidFuzz returns 0.0 here too.
        assertEquals(83.33333333333334, Fuzz.ratio("aaaaa", "aaaaayy"))
        assertEquals(0.0, Fuzz.ratio("aaaaa", "aaaaayy", scoreCutoff = 83.33333333333334))
        // ...and its advice: subtract a small margin.
        assertEquals(83.33333333333334, Fuzz.ratio("aaaaa", "aaaaayy", scoreCutoff = 83.33333333333334 - 1e-9))
        val best = extractOne("aaaaa", listOf("zzz", "aaaaayy"), scorer = Scorers.Ratio)!!
        assertEquals(listOf(1), extractAll("aaaaa", listOf("zzz", "aaaaayy"), scorer = Scorers.Ratio, scoreCutoff = best.score - 1e-9).map { it.index })
    }

    @Test
    fun extraction() {
        val choices = listOf("Atlanta Falcons", "New York Jets", "New York Giants", "Dallas Cowboys")
        assertEquals(
            ExtractedResult(choice = "New York Jets", score = 100.0, index = 1),
            extractOne("new york jets", choices, processor = ::defaultProcess),
        )
        assertEquals(2, extractTop("new york", choices, limit = 2, processor = ::defaultProcess).size)
        assertEquals(3, extractTop("new york", choices, scorer = Scorers.TokenSetRatio, limit = 3).size)
        // Defaults: WeightedRatio, limit 5.
        assertEquals(extractTop("new york", choices, scorer = Scorers.WeightedRatio, limit = 5), extractTop("new york", choices))

        val exact = Scorer { a, b, _ -> if (a == b) 100.0 else 0.0 }
        assertEquals(0.0, extractOne("query", choices, scorer = exact)?.score)

        val cities = listOf(City("New York", 8300000), City("Newark", 300000))
        assertEquals(
            ExtractedItem(item = City(name = "New York", population = 8300000), score = 100.0, index = 0),
            extractOne("new york", cities, keySelector = { it.name }, processor = ::defaultProcess),
        )
    }

    @Test
    fun multiFieldExtraction() {
        val products = listOf(
            Product("Caffè Latte", listOf("latte", "milk")),
            Product("Espresso", listOf("shot", "doppio")),
        )
        // Written with implicit `it`, as in the README.
        val top = extractTop("doppio", products,
            keySelectors = listOf({ it.name }, { it.keywords.joinToString(" ") }),
            processor = ::searchFold)
        assertEquals("Espresso", top.first().item.name)
        assertEquals(90.0, top.first().score)
    }

    @Test
    fun preparedChoices() {
        val products = listOf(
            Product("Caffè Latte", listOf("latte", "milk")),
            Product("Espresso", listOf("shot", "doppio")),
            Product("Doppio Macchiato", listOf("espresso", "foam")),
        )
        val menu = prepareChoices(products, { it.name }, ::searchFoldCompact)
        val top = menu.extractTop("cafe late", limit = 2)
        assertEquals(2, top.size)
        assertEquals(FieldMatch(products[0], score = 90.0, index = 0, field = 0, rawScore = 90.0), top.first())
        // Same scores and order as the plain call.
        assertEquals(
            extractTop("cafe late", products, keySelector = { it.name }, processor = ::searchFoldCompact, limit = 2)
                .map { it.index to it.score },
            top.map { it.index to it.score },
        )
        // A list of plain strings.
        val names = prepareChoices(listOf("Atlanta Falcons", "New York Jets"), ::defaultProcess)
        assertEquals(1, names.extractOne("new york jets")?.index)
    }

    @Test
    fun weightedFields() {
        val products = listOf(
            Product("Caffè Latte", listOf("latte", "milk")),
            Product("Espresso", listOf("shot", "doppio")),
            Product("Doppio Macchiato", listOf("espresso", "foam")),
        )
        // With keySelectors the two tie at 90.0 (and input order puts Espresso first).
        val unweighted = extractTop("doppio", products,
            keySelectors = listOf({ it.name }, { it.keywords.joinToString(" ") }),
            processor = ::searchFold)
        assertEquals(listOf(90.0, 90.0), unweighted.take(2).map { it.score })

        // Written as in the README.
        val menu = prepareChoices(products, listOf(
            Field({ it.name }),                                             // weight 1.0
            Field({ it.keywords.joinToString(" ") }, weight = 0.85,         // keywords count for less...
                  scorer = Scorers.TokenSetRatio),                          // ...and are matched as whole words
        ), ::searchFold)
        val top = menu.extractTop("doppio")
        assertEquals(FieldMatch(products[2], score = 90.0, index = 2, field = 0, rawScore = 90.0), top[0])
        assertEquals(FieldMatch(products[1], score = 85.0, index = 1, field = 1, rawScore = 100.0), top[1])
    }

    @Test
    fun inclusiveCutoffs() {
        val choices = listOf("zzz", "aaaaayy")
        val best = extractOne("aaaaa", choices, scorer = Scorers.Ratio)!!        // score 83.33333333333334
        assertEquals(83.33333333333334, best.score)
        assertEquals(emptyList(), extractAll("aaaaa", choices, scorer = Scorers.Ratio, scoreCutoff = best.score))
        assertEquals(
            listOf("aaaaayy"),
            extractAll("aaaaa", choices, scorer = Scorers.Ratio.inclusive(), scoreCutoff = best.score).map { it.choice },
        )
    }

    @Test
    fun highlightingFoldedText() {
        assertEquals(listOf(0..4), matchingRanges("caffe", "Caffè Latte", Folding.SearchFold))
        assertEquals("Caffè", "Caffè Latte".substring(0, 5))
        assertEquals(listOf(0..5), matchingRanges("strasse", "Straße 12", Folding.SearchFold))
        assertEquals("Straße", "Straße 12".substring(0, 6))
        // What the two-argument form does with the original strings.
        assertEquals(listOf(1..3, 10..10), matchingRanges("caffe", "Caffè Latte"))

        assertEquals(
            ScoreAlignment(score = 100.0, srcStart = 0, srcEnd = 3, destStart = 5, destEnd = 8),
            Fuzz.partialRatioAlignment("lat", "iced latte"),
        )
        assertEquals(null, Fuzz.partialRatioAlignment("abc", "xyz", scoreCutoff = 50.0))
    }

    @Test
    fun compactFold() {
        assertEquals("bacon  gouda   egg", searchFold("Bacon, Gouda & Egg"))
        assertEquals("bacon gouda egg", searchFoldCompact("Bacon, Gouda & Egg"))
        assertEquals(90.9090909090909, Fuzz.ratio("bacon gouda egg", "Bacon, Gouda & Egg", processor = ::searchFold))
        assertEquals(100.0, Fuzz.ratio("bacon gouda egg", "Bacon, Gouda & Egg", processor = ::searchFoldCompact))
        // The fold notes.
        assertEquals("strasse", searchFold("STRAẞE"))
        assertEquals("がっこう", searchFold("がっこう"))
        assertEquals("בית ספר", searchFold("בית־ספר"))
    }

    @OptIn(ExperimentalKmatchApi::class)
    @Test
    fun searchAsYouType() {
        assertEquals(100.0, Fuzz.partialRatio("lat", "chocolate"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("lat", "latte"))
        assertEquals(0.0, Fuzz.tokenPrefixRatio("lat", "chocolate"))
        assertEquals(100.0, Fuzz.tokenPrefixRatio("iced tea", "iced black tea"))
        assertEquals(71.42857142857143, Fuzz.tokenPrefixRatio("iced tea", "iced latte"))
        assertEquals(75.0, Fuzz.tokenPrefixRatio("capu", "cappuccino"))

        val names = listOf("Chocolate Cake", "Iced Caffè Latte", "Latte", "Iced Tea")
        val top = extractTop("ice la", names, scorer = Scorers.TokenPrefixRatio, processor = ::searchFold)
        assertEquals(listOf("Iced Caffè Latte" to 100.0, "Iced Tea" to 60.0), top.take(2).map { it.choice to it.score })
        // The default scorer prefers Iced Tea, narrowly.
        val default = extractTop("ice la", names, processor = ::searchFold)
        assertEquals(listOf("Iced Tea" to 71.42857142857143, "Iced Caffè Latte" to 71.25), default.take(2).map { it.choice to it.score })
    }

    @Test
    fun dedupeAndHighlighting() {
        assertEquals(
            listOf("Frodo Baggins", "Gandalf"),
            dedupe(listOf("Frodo Baggins", "Frodo Baggin", "F. Baggins", "Gandalf")),
        )
        val products = listOf(Product("Cold Brew", emptyList()), Product("Brew, Cold", emptyList()), Product("Espresso", emptyList()))
        assertEquals(2, dedupe(products, keySelector = { it.name }).size)

        val choice = "the new york times"
        assertEquals("new york", matchingRanges("new york", choice).joinToString("") { choice.substring(it.first, it.last + 1) })
        val blocks: List<MatchingBlock> = matchingBlocks("kitten", "sitting")
        assertEquals(4, blocks.sumOf { it.length }) // "ittn": the longest common subsequence
    }

    @Test
    fun accentInsensitiveSearch() {
        assertEquals(100.0, Fuzz.ratio("caffe latte", "Caffè Latte", processor = ::searchFold))
        assertEquals("Lodz", stripAccents("Łódź"))
        assertEquals("caffe", searchFold("  Caffè! "))
    }

    @Test
    fun parityNotes() {
        // "How parity is verified" and "What's new in 1.0.1".
        assertEquals(83.33333333333334, Fuzz.partialRatio("abbabbaabba", "bababa"))
        assertEquals(83.33333333333334, Fuzz.partialRatio("abbabbaabba", "bababa", scoreCutoff = 83.33333333333334))
        assertEquals(100.0, Fuzz.tokenSortRatio("Łódź Kaliska", "Kaliska Łódź"))
        assertEquals(66.66666666666667, Fuzz.tokenSortRatio("Zürich HB", "HB Zürich"))
    }
}
