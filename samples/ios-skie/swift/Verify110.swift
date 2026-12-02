// Swift-side check of the API added in kmatch 1.1.0, through the
// SKIE-enhanced framework. The names used here are the ones listed in the
// README under "Using kmatch from Swift".
import Foundation
import KmatchKit

var failures = 0

func check(_ name: String, _ ok: Bool, _ detail: String = "") {
    if ok {
        print("PASS  \(name) \(detail)")
    } else {
        print("FAIL  \(name) \(detail)")
        failures += 1
    }
}

let process: (String) -> String = { s in ProcessKt.defaultProcess(s: s) }
let fold: (String) -> String = { s in FoldKt.searchFold(s: s) }

// 1. Prepared choices over a Swift array of strings.
let teams = ["Atlanta Falcons", "New York Jets", "New York Giants", "Dallas Cowboys"]
let prepared = FieldsKt.prepareChoices(choices: teams, processor: process)
check("prepareChoices.size", prepared.size == 4)
if let best = prepared.extractOne(query: "new york jets", scorer: Scorers.shared.WeightedRatio, scoreCutoff: nil) {
    check("prepared.extractOne", best.score == 100.0 && best.index == 1 && best.field == 0, "-> \(String(describing: best.item)) \(best.score)")
} else {
    check("prepared.extractOne", false, "returned nil")
}
let top = prepared.extractTop(query: "new york", limit: 2, scorer: Scorers.shared.WeightedRatio, scoreCutoff: nil)
check("prepared.extractTop", top.count == 2 && top[0].index == 1 && top[1].index == 2)

// 2. Weighted fields, with a Kotlin class from this framework as the item.
let weighted = Sample110Kt.kotlinSide110()
check("kotlinSide110 (weighted fields, folded ranges, inclusive cutoff from Kotlin)", weighted == 100.0)

// 3. Inclusive cutoff.
let inclusive = ExtractKt.inclusive(Scorers.shared.Ratio)
check("plain cutoff follows RapidFuzz", Scorers.shared.Ratio.score(s1: "aaaaa", s2: "aaaaayy", scoreCutoff: KotlinDouble(double: 83.33333333333334)) == 0.0)
check("inclusive cutoff", inclusive.score(s1: "aaaaa", s2: "aaaaayy", scoreCutoff: KotlinDouble(double: 83.33333333333334)) == 83.33333333333334)

// 4. Highlight ranges in the original text for folded matching.
let ranges = AlignKt.matchingRanges(query: "caffe", choice: "Caffè Latte", folding: Folding.searchFold)
check("matchingRanges(folding:)", ranges.count == 1 && ranges[0].first == 0 && ranges[0].last == 4)
let plain = AlignKt.matchingRanges(query: "new york", choice: "the new york times")
check("matchingRanges (1.0 form still resolves)", plain.count >= 1)

// 5. partialRatioAlignment.
if let a = Fuzz.shared.partialRatioAlignment(s1: "lat", s2: "iced latte", processor: nil, scoreCutoff: nil) {
    check("partialRatioAlignment", a.score == 100.0 && a.srcStart == 0 && a.srcEnd == 3 && a.destStart == 5 && a.destEnd == 8)
} else {
    check("partialRatioAlignment", false, "returned nil")
}
check("partialRatioAlignment below cutoff is nil", Fuzz.shared.partialRatioAlignment(s1: "abc", s2: "xyz", processor: nil, scoreCutoff: KotlinDouble(double: 50.0)) == nil)

// 6. searchFoldCompact and the fold fixes.
check("searchFoldCompact", FoldKt.searchFoldCompact(s: "Bacon, Gouda & Egg") == "bacon gouda egg")
check("fold keeps voiced kana", fold("がっこう") == "がっこう")
check("fold folds capital sharp s", fold("STRAẞE") == "strasse")

// 7. The experimental prefix scorer.
check("tokenPrefixRatio", Fuzz.shared.tokenPrefixRatio(s1: "lat", s2: "latte", processor: nil, scoreCutoff: nil) == 100.0
    && Fuzz.shared.tokenPrefixRatio(s1: "lat", s2: "chocolate", processor: nil, scoreCutoff: nil) == 0.0)
let suggestions = ExtractKt.extractTop(query: "ice la", choices: ["Chocolate Cake", "Iced Caffè Latte", "Latte", "Iced Tea"], limit: 5, scorer: Scorers.shared.TokenPrefixRatio, processor: fold, scoreCutoff: nil)
check("Scorers.TokenPrefixRatio in extractTop", suggestions.first?.choice == "Iced Caffè Latte" && suggestions.first?.score == 100.0)

if failures > 0 {
    print("\n\(failures) FAILURE(S)")
    exit(1)
}
print("\nALL 1.1.0 SWIFT-SIDE CHECKS PASSED")
