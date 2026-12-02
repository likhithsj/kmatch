import io.github.likhithsj.kmatch.Field
import io.github.likhithsj.kmatch.Folding
import io.github.likhithsj.kmatch.Fuzz
import io.github.likhithsj.kmatch.Scorers
import io.github.likhithsj.kmatch.inclusive
import io.github.likhithsj.kmatch.matchingRanges
import io.github.likhithsj.kmatch.prepareChoices
import io.github.likhithsj.kmatch.searchFold
import io.github.likhithsj.kmatch.searchFoldCompact

/**
 * The API added in 1.1.0, used from Kotlin code compiled for the Apple
 * targets (only part of the build with KMATCH_LOCAL=1, until 1.1.0 is the
 * pinned published version).
 */
data class MenuItem(val name: String, val keywords: String)

fun kotlinSide110(): Double {
    val items = listOf(MenuItem("Caffè Latte", "latte milk"), MenuItem("Espresso", "shot doppio"), MenuItem("Doppio Macchiato", "espresso foam"))
    val menu = prepareChoices(items, listOf(
        Field({ it.name }),
        Field({ it.keywords }, weight = 0.85, scorer = Scorers.TokenSetRatio),
    ), ::searchFold)
    val top = menu.extractTop("doppio")
    check(top[0].item.name == "Doppio Macchiato" && top[1].score == 85.0 && top[1].field == 1)
    check(prepareChoices(items, { it.name }, ::searchFoldCompact).extractOne("cafe late")!!.index == 0)
    check(matchingRanges("caffe", "Caffè Latte", Folding.SearchFold) == listOf(0..4))
    check(Scorers.Ratio.inclusive().score("aaaaa", "aaaaayy", 83.33333333333334) == 83.33333333333334)
    return Fuzz.partialRatioAlignment("lat", "iced latte")!!.score
}
