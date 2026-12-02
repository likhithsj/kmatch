package io.github.likhithsj.kmatch

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertNull
import kotlin.test.assertTrue

class FieldsTest {

    private data class Product(val id: Int, val name: String, val tags: List<String>)

    private val products = listOf(
        Product(1, "Caffè Latte", listOf("milk", "espresso")),
        Product(2, "Espresso", listOf("shot", "doppio")),
        Product(3, "Chai Tea Latte", listOf("spiced")),
        Product(4, "Matcha Latte", listOf("green tea")),
        Product(5, "Cold Brew", listOf("slow steeped")),
    )

    private val tagWeight = 0.85
    private val fields = listOf(
        Field<Product>({ it.name }),
        Field<Product>({ it.tags.joinToString(" ") }, weight = tagWeight),
    )
    private val menu = prepareChoices(products, fields, ::searchFold)

    @Test
    fun aMatchInAWeightedFieldIsScaledAndReportsItsField() {
        val hit = menu.extractOne("doppio")!!
        assertEquals(2, hit.item.id)
        assertEquals(1, hit.field)
        assertEquals(Fuzz.weightedRatio("doppio", "shot doppio"), hit.rawScore)
        assertEquals(90.0, hit.rawScore)
        assertEquals(hit.rawScore * tagWeight, hit.score)
        assertEquals(1, hit.index)
    }

    @Test
    fun aNameMatchOutranksAnEquallyGoodTagMatch() {
        val hits = menu.extractSorted("espresso", scoreCutoff = 60.0)
        assertEquals(listOf(2, 1), hits.map { it.item.id })
        assertEquals(0, hits[0].field)
        assertEquals(100.0, hits[0].score)
        assertEquals(1, hits[1].field)
        assertTrue(hits[1].score <= 100.0 * tagWeight)
    }

    @Test
    fun theCutoffAppliesToTheWeightedScore() {
        val weighted = 90.0 * tagWeight
        assertNull(menu.extractOne("doppio", scoreCutoff = 80.0))
        // Exactly on the weighted score: kept.
        assertEquals(weighted, menu.extractOne("doppio", scoreCutoff = weighted)?.score)
        assertTrue(menu.extractAll("doppio", scoreCutoff = weighted + 0.001).none { it.item.id == 2 })
    }

    @Test
    fun aFieldCanBringItsOwnScorer() {
        // Tags as whole words: "tea" is a tag word of Matcha Latte ("green tea").
        val wholeWordTags = listOf(
            Field<Product>({ it.name }),
            Field<Product>({ it.tags.joinToString(" ") }, weight = tagWeight, scorer = Scorers.TokenSetRatio),
        )
        val wholeWordMenu = prepareChoices(products, wholeWordTags, ::searchFold)
        val matcha = wholeWordMenu.extractAll("tea").single { it.item.id == 4 }
        assertEquals(1, matcha.field)
        assertEquals(100.0, matcha.rawScore)
        assertEquals(100.0 * tagWeight, matcha.score)
        // The name field still uses the call's scorer.
        val chai = wholeWordMenu.extractAll("tea").single { it.item.id == 3 }
        assertEquals(0, chai.field)
        assertEquals(Fuzz.weightedRatio("tea", "chai tea latte"), chai.score)
    }

    @Test
    fun unweightedFieldsEqualTheKeySelectorsOverload() {
        val plainFields = listOf(Field<Product>({ it.name }), Field<Product>({ it.tags.joinToString(" ") }))
        val selectors = listOf<(Product) -> String>({ it.name }, { it.tags.joinToString(" ") })
        for (query in listOf("latte", "doppio", "green", "cold brw", "zzz", "")) {
            for (cutoff in listOf(null, 0.0, 55.0, 90.0)) {
                val expected = extractAll(query, products, selectors, processor = ::searchFold, scoreCutoff = cutoff)
                val actual = prepareChoices(products, plainFields, ::searchFold).extractAll(query, scoreCutoff = cutoff)
                assertEquals(expected.map { Triple(it.item, it.score, it.index) }, actual.map { Triple(it.item, it.score, it.index) }, "$query / $cutoff")
                assertTrue(actual.all { it.score == it.rawScore })
            }
        }
    }

    @Test
    fun weightedResultsEqualTheDefinitionComputedByHand() {
        // Definition: an item's score is the best of weight x weightedRatio
        // over its fields, kept when it reaches the cutoff.
        assertEquals(products.size, menu.size)
        for (query in listOf("latte", "doppio", "caffe late", "tea", "x", "")) {
            val q = searchFold(query)
            for (cutoff in listOf(null, 50.0, 76.5, 100.0)) {
                val expected = products.mapIndexedNotNull { index, p ->
                    val name = Fuzz.weightedRatio(q, searchFold(p.name))
                    val tags = Fuzz.weightedRatio(q, searchFold(p.tags.joinToString(" "))) * tagWeight
                    val best = if (tags > name) FieldMatch(p, tags, index, 1, tags / tagWeight) else FieldMatch(p, name, index, 0, name)
                    best.takeIf { it.score >= (cutoff ?: 0.0) }
                }
                val actual = menu.extractAll(query, scoreCutoff = cutoff)
                assertEquals(expected.map { Triple(it.index, it.field, it.score) }, actual.map { Triple(it.index, it.field, it.score) }, "$query / $cutoff")
                assertEquals(expected.sortedByDescending { it.score }.map { it.index }, menu.extractSorted(query, scoreCutoff = cutoff).map { it.index })
                assertEquals(expected.sortedByDescending { it.score }.take(2).map { it.index }, menu.extractTop(query, limit = 2, scoreCutoff = cutoff).map { it.index })
                val top = expected.maxByOrNull { it.score }
                val first = expected.firstOrNull { it.score == top?.score }
                assertEquals(first?.index, menu.extractOne(query, scoreCutoff = cutoff)?.index, "one $query / $cutoff")
            }
        }
    }

    @Test
    fun singleKeyPreparedChoicesEqualExtractForEveryScorer() {
        val names = products.map { it.name } + listOf("", "Iced Caffè Latte", "latte", "LATTE!!")
        val custom = Scorer { a, b, _ -> if (a == b) 100.0 else 0.0 }
        val scorers = listOf(
            Scorers.Ratio, Scorers.PartialRatio, Scorers.TokenSortRatio, Scorers.TokenSetRatio, Scorers.TokenRatio,
            Scorers.PartialTokenSortRatio, Scorers.PartialTokenSetRatio, Scorers.PartialTokenRatio,
            Scorers.WeightedRatio, Scorers.QuickRatio, custom,
        )
        for (processor in listOf<((String) -> String)?>(null, ::defaultProcess, ::searchFold)) {
            val prepared = prepareChoices(names, processor = processor)
            val preparedByKey = prepareChoices(products, { it.name }, processor)
            for (scorer in scorers) {
                for (query in listOf("latte", "caffe latte", "iced", "", "esspreso")) {
                    for (cutoff in listOf(null, 0.0, 60.0, 85.5, 100.0)) {
                        val expected = extractAll(query, names, scorer, processor, cutoff)
                        val actual = prepared.extractAll(query, scorer, cutoff)
                        assertEquals(expected.map { it.index to it.score }, actual.map { it.index to it.score }, "$query / $cutoff")
                        val one = extractOne(query, names, scorer, processor, cutoff)
                        val preparedOne = prepared.extractOne(query, scorer, cutoff)
                        assertEquals(one?.let { it.index to it.score }, preparedOne?.let { it.index to it.score }, "one $query / $cutoff")
                        assertEquals(
                            extractTop(query, products, { it.name }, 3, scorer, processor, cutoff).map { it.item to it.score },
                            preparedByKey.extractTop(query, 3, scorer, cutoff).map { it.item to it.score },
                        )
                    }
                }
            }
        }
    }

    @Test
    fun typeInferenceWorksWithoutSpellingOutTheItemType() {
        // As the README writes it.
        val byName = prepareChoices(products, { it.name }, ::searchFold)
        assertEquals(1, byName.extractOne("caffe latte")!!.item.id)
        val weighted = prepareChoices(products, listOf(
            Field({ it.name }),
            Field({ it.tags.joinToString(" ") }, weight = 0.85),
        ), ::searchFold)
        assertEquals(2, weighted.extractTop("doppio").first().item.id)
        // A bare processor after a list of strings is the processor, not a key.
        val names = prepareChoices(listOf("Caffè Latte", "Espresso"), ::searchFold)
        assertEquals(100.0, names.extractOne("CAFFE LATTE")!!.score)
    }

    @Test
    fun invalidArgumentsAreRejected() {
        assertFailsWith<IllegalArgumentException> { Field<Product>({ it.name }, weight = 0.0) }
        assertFailsWith<IllegalArgumentException> { Field<Product>({ it.name }, weight = 1.5) }
        assertFailsWith<IllegalArgumentException> { Field<Product>({ it.name }, weight = Double.NaN) }
        assertFailsWith<IllegalArgumentException> { prepareChoices(products, emptyList<Field<Product>>()) }
        assertFailsWith<IllegalArgumentException> { prepareChoices(products, fields).extractTop("q", limit = -1) }
        assertEquals(emptyList(), prepareChoices(products, fields).extractTop("latte", limit = 0))
        assertEquals(emptyList(), prepareChoices(emptyList<Product>(), fields).extractAll("latte"))
    }

    @Test
    fun tiesGoToTheEarlierItemAndTheEarlierField() {
        val twins = listOf("latte", "latte", "mocha")
        val both = listOf(Field<String>({ it }), Field<String>({ it }))
        val prepared = prepareChoices(twins, both)
        val hit = prepared.extractOne("latte")!!
        assertEquals(0, hit.index)
        assertEquals(0, hit.field)
        assertEquals(listOf(0, 1, 2), prepared.extractSorted("latte").map { it.index })
    }

    @Test
    fun aPreparedInstanceDoesNotSeeLaterChangesToTheListsItWasBuiltFrom() {
        val source = mutableListOf("latte", "mocha")
        val fieldList = mutableListOf(Field<String>({ it }))
        val prepared = prepareChoices(source, fieldList)
        val before = prepared.extractAll("latte")
        source.add("latte macchiato")
        fieldList.add(Field({ it.reversed() }, weight = 0.5))
        fieldList.removeAt(0)
        assertEquals(2, prepared.size)
        assertEquals(before, prepared.extractAll("latte"))
    }

    @Test
    fun withStringsAFunctionIsTheProcessorUnlessNamedAsTheKey() {
        val lines = listOf("Hello:World", "Foo:Bar")
        // Trailing lambda or positional: the processor, applied to the query too.
        val processed = prepareChoices(lines) { it.substringBefore(':') }
        assertEquals(100.0, processed.extractOne("Hello:zzzzzzzzzzzz", Scorers.Ratio)!!.score)
        assertEquals(processed.extractAll("Hello:zzzz"), prepareChoices(lines, { it.substringBefore(':') }).extractAll("Hello:zzzz"))
        // Named: a key, which the query does not go through.
        val keyed = prepareChoices(lines, keySelector = { it.substringBefore(':') })
        assertEquals(Fuzz.ratio("Hello:zzzzzzzzzzzz", "Hello"), keyed.extractOne("Hello:zzzzzzzzzzzz", Scorers.Ratio)!!.score)
        assertEquals("Hello:World", keyed.extractOne("Hello", Scorers.Ratio)!!.item)
    }
}
