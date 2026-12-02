# kmatch

[![Maven Central](https://img.shields.io/maven-central/v/io.github.likhithsj/kmatch)](https://central.sonatype.com/artifact/io.github.likhithsj/kmatch)
[![CI](https://github.com/likhithsj/kmatch/actions/workflows/ci.yml/badge.svg)](https://github.com/likhithsj/kmatch/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/License-MIT-blue.svg)](LICENSE)

Fast, RapidFuzz-compatible fuzzy string matching for Kotlin Multiplatform.

- **Verified parity** — bit-exact with [RapidFuzz](https://github.com/rapidfuzz/RapidFuzz)'s C++ backend, checked against 4,608 golden vectors (scores, `scoreCutoff` behavior down to cutoffs placed exactly on a score, and match positions) on every commit, plus a [differential fuzzer](tools/differential-fuzz/) that compares random inputs against the real thing. Tune thresholds in a Python notebook, ship the numbers to Kotlin unchanged.
- **Bit-parallel core** — Hyyrö's bit-parallel LCS packs the DP column into machine words; extraction prepares the query once per scan (code points, tokens and match masks, for all ten presets) and short-circuits on `scoreCutoff`. `prepareChoices` does the same for the collection, once, so a search box only pays for the query on each keystroke.
- **Made for search boxes** — weighted fields (a name outranks a tag), accent folding whose highlights still land on the original text, cutoffs that are exactly inclusive when you ask for it.
- **Correct on full Unicode** — all algorithms operate on code points, never UTF-16 chars. A single emoji is one symbol, astral-plane characters sort correctly, and `defaultProcess` uses the exact Unicode tables of RapidFuzz's C++ backend.
- **19 KMP targets, one dependency line** — JVM (serves Android), JS, Wasm, iOS (including `iosX64`), macOS, watchOS, tvOS, Linux, Windows, Android Native.
- **Zero runtime dependencies**, MIT licensed.

> **Name note:** several unrelated projects are also called "kmatch"/"KMatcher" (including a Kotlin pattern-matching DSL). This library is fuzzy *string* matching, has no DSL, and lives at the Maven coordinate `io.github.likhithsj:kmatch` — when in doubt, that coordinate is the identity.

**Contents:** [Try it](#try-it) · [Install](#install) · [API at a glance](#api-at-a-glance) · [Scorers](#scorers) · [Extraction](#extraction) · [Prepared choices](#search-the-same-collection-repeatedly-preparechoices) · [Weighted fields](#weighted-fields) · [Inclusive cutoffs](#inclusive-cutoffs) · [Dedupe and match highlighting](#dedupe-and-match-highlighting) · [Accent-insensitive search](#accent-insensitive-search) · [Search-as-you-type scoring](#search-as-you-type-scoring-experimental) · [Using kmatch from Swift](#using-kmatch-from-swift) · [How parity is verified](#how-parity-is-verified) · [Performance](#performance) · [What's new in 1.1.0](#whats-new-in-110) · [What was new in 1.0.1](#what-was-new-in-101) · [Release history and roadmap](#release-history-and-roadmap) · [Samples](#samples) · [Building and testing](#building-and-testing)

## Try it

**[Live playground →](https://likhithsj.github.io/kmatch/)** — compare strings across every scorer, search a collection with match highlighting, flip the accent fold on and off, and play with category boosts (raw vs boosted ranking, side by side), running the real library as Kotlin/JS in your browser. **[API docs →](https://likhithsj.github.io/kmatch/api/)** (Source in [`demo/`](demo/).)

New to the codebase? **[docs/learn/](docs/learn/)** is a seven-part guided tour — where execution starts, the journey of a call through every file, the scoring math, the bit-parallel trick, a map of every file, how a push becomes a published release, and how categories and priorities work around the library.

## Install

```kotlin
implementation("io.github.likhithsj:kmatch:1.1.0")
```

One dependency line for all 19 targets: JVM/Android, iOS (device + both simulators), macOS, watchOS, tvOS, JS, Wasm, Linux, Windows, Android Native — Gradle selects the right artifact automatically. The JVM artifact targets Java 8 bytecode, so it runs on any JVM from 8 up. Consuming from Swift? See the [SKIE sample](samples/ios-skie/).

**Requirements.** Any JVM from 8 up. Gradle picks the right artifact from the one coordinate above; Maven and other non-Gradle builds should depend on the JVM artifact directly, `io.github.likhithsj:kmatch-jvm:1.1.0`. The non-JVM artifacts need a reasonably recent Kotlin toolchain in the consuming project; the library is built with Kotlin 2.2.21. The only dependency is the Kotlin standard library.

**Upgrading from 1.0.x.** 1.1.0 only adds API: nothing was removed or changed, so code written against 1.0.0 or 1.0.1 keeps compiling, already-compiled code keeps linking, and all ten scorers return exactly the scores they returned in 1.0.1. One thing behaves differently on purpose: `searchFold` and `stripAccents` no longer damage Japanese, Thai, Lao and Indic text or delete Hebrew punctuation, and they now fold `ẞ`. [What's new in 1.1.0](#whats-new-in-110) lists everything. Coming from 1.0.0, you also get the two parity fixes of [1.0.1](#what-was-new-in-101).

Want to see it inside a real app? [`samples/starbucks-menu/`](samples/starbucks-menu/) is an Android + iOS app that pulls a real menu from the web and searches it with kmatch. All samples are listed [below](#samples).

## API at a glance

Everything is in the package `io.github.likhithsj.kmatch`.

| You want to | Use |
|---|---|
| Score two strings | `Fuzz.ratio`, `partialRatio`, `tokenSortRatio`, `tokenSetRatio`, `tokenRatio`, `partialTokenSortRatio`, `partialTokenSetRatio`, `partialTokenRatio`, `weightedRatio`, `quickRatio` |
| Find the best matches in a collection | `extractOne`, `extractTop`, `extractSorted`, `extractAll`: over strings, over your own records with `keySelector`, or over several fields per record with `keySelectors` |
| Search the same collection again and again | `prepareChoices(...)` once, then `.extractTop(query)` and friends on the result. *New in 1.1.0* |
| Rank a name match above a tag match | `prepareChoices(items, listOf(Field(...), Field(..., weight = 0.85)))`. *New in 1.1.0* |
| Choose how extraction scores | One of the ten `Scorers` presets (`Scorers.WeightedRatio` is the default), or your own `Scorer { a, b, cutoff -> ... }` |
| Keep everything scoring at least X, exactly | `Scorers.Ratio.inclusive()` (any scorer). *New in 1.1.0* |
| Clean text before scoring | `defaultProcess` (RapidFuzz's own), `searchFold` (accent-insensitive search), `searchFoldCompact` (the same, without doubled spaces; *new in 1.1.0*), `stripAccents` (the fold alone) |
| Collapse near-duplicates | `dedupe` |
| Show why something matched | `matchingRanges` (with a `Folding` for text scored through a processor; *new in 1.1.0*), `matchingBlocks`, `Fuzz.partialRatioAlignment` (*new in 1.1.0*) |
| Score while the user is still typing | `Fuzz.tokenPrefixRatio`, `Scorers.TokenPrefixRatio`. *New in 1.1.0, experimental* |
| Call kmatch from Swift | The same API; the few names Swift spells differently are listed under [Using kmatch from Swift](#using-kmatch-from-swift) |

Every scorer and every `extract*` function takes an optional `processor` and an optional `scoreCutoff`. The sections below go through each row; the [API reference](https://likhithsj.github.io/kmatch/api/) has the full signatures.

## Scorers

All scorers return a `Double` on RapidFuzz's 0–100 scale and match its output exactly:

```kotlin
import io.github.likhithsj.kmatch.Fuzz
import io.github.likhithsj.kmatch.defaultProcess

Fuzz.ratio("this is a test", "this is a test!")        // 96.55172413793103
Fuzz.partialRatio("this is a test", "this is a test!") // 100.0
Fuzz.tokenSortRatio("fuzzy wuzzy was a bear", "wuzzy fuzzy was a bear") // 100.0
Fuzz.tokenSetRatio("fuzzy was a bear but not a dog", "fuzzy was a bear") // 100.0
Fuzz.weightedRatio("this is a test", "this is a new test!!")  // WRatio
Fuzz.quickRatio("this is a test", "this is a new test!!")     // QRatio

// RapidFuzz's default preprocessing: lowercase, non-alphanumeric -> space, trim.
Fuzz.ratio("Test String!", "test string", processor = ::defaultProcess) // 100.0

// scoreCutoff: results below the cutoff return 0.0.
Fuzz.ratio("hello world", "hello world!", scoreCutoff = 99.0) // 0.0
```

Full surface: `ratio`, `partialRatio`, `tokenSortRatio`, `tokenSetRatio`, `tokenRatio`, `partialTokenSortRatio`, `partialTokenSetRatio`, `partialTokenRatio`, `weightedRatio` (WRatio), `quickRatio` (QRatio), `partialRatioAlignment`, `defaultProcess`.

`scoreCutoff` behaves exactly as RapidFuzz's `score_cutoff`: a result below it comes back as 0.0. Right at the boundary, floating-point rounding decides, in RapidFuzz and here alike: `Fuzz.ratio("aaaaa", "aaaaayy")` is 83.33333333333334, yet passing that same value as the cutoff returns 0.0 in both libraries. So do not pass a score you computed earlier as the cutoff of a plain scorer. To ask for "everything at least as good as this one", use an [inclusive scorer](#inclusive-cutoffs) in extraction, or subtract a small margin: `scoreCutoff = best.score - 1e-9`.

Note that `ratio` is indel-based (insertions and deletions only), **not** normalized Levenshtein: `ratio("myself", "me")` is 50 under indel, 33.3 under Levenshtein. This matches RapidFuzz and fuzzywuzzy semantics and is the single most common porting error.

## Extraction

```kotlin
import io.github.likhithsj.kmatch.*

val choices = listOf("Atlanta Falcons", "New York Jets", "New York Giants", "Dallas Cowboys")

extractOne("new york jets", choices, processor = ::defaultProcess)
// ExtractedResult(choice="New York Jets", score=100.0, index=1)

extractTop("new york", choices, limit = 2, processor = ::defaultProcess)
extractSorted("new york", choices, scoreCutoff = 50.0)
extractAll("new york", choices)

// Custom scorers are a fun interface:
val exact = Scorer { a, b, _ -> if (a == b) 100.0 else 0.0 }
extractOne("query", choices, scorer = exact)
```

Every `extract*` function scores with `Scorers.WeightedRatio` unless told otherwise, and `extractTop` returns 5 results by default. The `Scorers` object holds a ready-made preset for each of the ten `Fuzz` functions:

```kotlin
extractTop("new york", choices, scorer = Scorers.TokenSetRatio, limit = 3)
```

Pass the preset itself rather than a lambda that calls `Fuzz.tokenSetRatio`: extraction recognizes the presets and prepares the query once for the whole scan (its code points, its words and its match masks), while a custom `Scorer` is called with plain strings for every choice. Results are `ExtractedResult(choice, score, index)` for strings and `ExtractedItem<T>(item, score, index)` for records, where `index` is the position in the input. `extractSorted` and `extractTop` keep input order among equal scores, and `extractOne` returns the first of the best, as RapidFuzz does.

Extraction is generic — score your records directly with a `keySelector` and get the records back:

```kotlin
data class City(val name: String, val population: Int)

extractOne("new york", cities, keySelector = { it.name }, processor = ::defaultProcess)
// ExtractedItem(item=City(name=New York, population=8300000), score=100.0, index=0)
```

Items with several searchable fields (display name, alias keywords, category) score best with `keySelectors` — each field is scored independently and the item takes its **best** field:

```kotlin
extractTop("doppio", products,
    keySelectors = listOf({ it.name }, { it.keywords.joinToString(" ") }),
    processor = ::searchFold)
// Espresso (keywords "shot doppio") wins at 90.0: a full partial match in the
// keyword field, x 0.9. The non-matching name could not dilute it.
```

All four functions (`extractOne`, `extractTop`, `extractSorted`, `extractAll`) have the `keySelectors` form. Prefer it over concatenating fields into one key: concatenation makes a strong hit in one short field compete with the combined length of all of them (`weightedRatio` down-scales a match once the key grows past 8× the query length), while per-field scoring keeps "best alias wins" semantics. When the fields should not count equally, use [weighted fields](#weighted-fields).

### Search the same collection repeatedly: `prepareChoices`

*New in 1.1.0.* A search box runs a new query on every keystroke against a collection that has not changed. `prepareChoices` does the per-choice work once, when the data loads:

```kotlin
// Once, when the menu loads:
val menu = prepareChoices(products, { it.name }, ::searchFoldCompact)

// On every keystroke:
menu.extractTop("cafe late", limit = 2)
// [FieldMatch(item=Product(name=Caffè Latte, ...), score=90.0, index=0, field=0, rawScore=90.0), ...]
```

A plain `extractTop(query, products, ...)` runs the processor over every choice and converts it to code points on every call. A `PreparedChoices` has done that already, so each search only prepares the query. It has the same four functions (`extractOne`, `extractTop`, `extractSorted`, `extractAll`), each taking a `scorer` and a `scoreCutoff`, and with a single key the scores and their order are identical to the corresponding `extract*` call; that is checked against `rapidfuzz.process` by the fuzzer. Instances are immutable: share one between threads, and build a new one when the collection changes. The arguments follow the `extract*` order: the collection, what to read from each item, how to clean it. For a list of plain strings there is nothing to read, so it is `prepareChoices(names, ::defaultProcess)`.

Results are `FieldMatch(item, score, index, field, rawScore)`. With one key, `field` is 0 and `rawScore` equals `score`; the two matter for weighted fields.

### Weighted fields

*New in 1.1.0.* With `keySelectors`, every field counts the same, so a product that merely carries "doppio" as a keyword ties with the product that is called "Doppio". Give each field a weight instead:

```kotlin
val menu = prepareChoices(products, listOf(
    Field({ it.name }),                                             // weight 1.0
    Field({ it.keywords.joinToString(" ") }, weight = 0.85,         // keywords count for less...
          scorer = Scorers.TokenSetRatio),                          // ...and are matched as whole words
), ::searchFold)

menu.extractTop("doppio")
// 1. Doppio Macchiato   score 90.0   field 0 (the name)
// 2. Espresso           score 85.0   field 1 (keyword "doppio": rawScore 100.0 x 0.85)
```

An item's score is its best field after weighting. `field` tells you which field won, which is what you need to show "matched in: keywords", and `rawScore` is that field's score before the weight. A weight is a number above 0 and at most 1, so it works as a ceiling: a keyword hit at 0.85 can never outrank a name hit above 85. Each field may have its own scorer; without one it uses the scorer of the call. `scoreCutoff` applies to the weighted score.

### Inclusive cutoffs

*New in 1.1.0.* The scorers follow RapidFuzz at the cutoff boundary, where rounding can drop a result whose score equals the cutoff (see [Scorers](#scorers)). That is right for parity and wrong for "show me everything at least as good as my best match". Wrap any scorer with `inclusive()` and a result is kept exactly when `score >= scoreCutoff`:

```kotlin
val choices = listOf("zzz", "aaaaayy")
val best = extractOne("aaaaa", choices, scorer = Scorers.Ratio)!!        // score 83.33333333333334

extractAll("aaaaa", choices, scorer = Scorers.Ratio, scoreCutoff = best.score)              // []  (RapidFuzz's boundary)
extractAll("aaaaa", choices, scorer = Scorers.Ratio.inclusive(), scoreCutoff = best.score)  // [aaaaayy]
```

Scores do not change, only which results survive a cutoff that sits within a hair of a score. Wrapped presets keep extraction's fast path, and `inclusive()` works on custom scorers and with `prepareChoices` too. It is kmatch's own addition, so with it the boundary deliberately no longer mirrors RapidFuzz.

## Dedupe and match highlighting

```kotlin
// Collapse near-duplicates (fuzzywuzzy process.dedupe semantics: each
// duplicate group keeps its longest entry).
dedupe(listOf("Frodo Baggins", "Frodo Baggin", "F. Baggins", "Gandalf"))
// [Frodo Baggins, Gandalf]

// Highlight why a choice matched: char-index ranges into the choice string.
matchingRanges("new york", "the new york times")   // ranges covering "new york"
matchingBlocks("kitten", "sitting")                // aligned blocks in both strings

// The same for text that was scored through a processor (new in 1.1.0):
// positions in the ORIGINAL string, ready to highlight what is on screen.
matchingRanges("caffe", "Caffè Latte", Folding.SearchFold)     // [0..4], which is "Caffè"
matchingRanges("strasse", "Straße 12", Folding.SearchFold)     // [0..5], which is "Straße"

// Where partialRatio found its match (new in 1.1.0; RapidFuzz's partial_ratio_alignment):
Fuzz.partialRatioAlignment("lat", "iced latte")
// ScoreAlignment(score=100.0, srcStart=0, srcEnd=3, destStart=5, destEnd=8)
```

`dedupe` defaults to `threshold = 70.0` and `Scorers.TokenSetRatio` (so reordered words count as duplicates), and has a generic form that returns your records: `dedupe(products, keySelector = { it.name })`. It compares every pair of items, so cost grows with the square of the list: fine for hundreds or a few thousand entries, not for millions.

`matchingBlocks` returns `MatchingBlock(aStart, bStart, length)` and `matchingRanges` returns `IntRange`s into the choice. Both recover one optimal indel alignment with Hirschberg's algorithm — linear memory, so long inputs are safe. Indices are UTF-16 char units, directly usable with `substring` or `AnnotatedString` (astral-plane characters handled correctly).

**Highlighting folded text.** If you score with `searchFold`, the two-argument `matchingRanges` cannot highlight correctly: given the original strings it does not see that `è` matched `e` (`matchingRanges("caffe", "Caffè Latte")` returns `[1..3, 10..10]`, skipping the `C` and the `è` and picking up the last `e` of "Latte"), and given the folded strings it returns positions in the folded text, which is a different length whenever a letter folds to two (`ß` to `ss`). Pass the `Folding` that matches your processor (`DefaultProcess`, `StripAccents`, `SearchFold` or `SearchFoldCompact`) and the match is found on the folded text while the ranges point into the original. An accent that the fold removed is highlighted with its letter, and punctuation between two matched words is included, so a match reads as one stretch.

**`partialRatioAlignment`** returns the score `partialRatio` returns plus the stretch of each string it was computed on: `s1[srcStart until srcEnd]` and `s2[destStart until destEnd]`, in UTF-16 units. It returns `null` when the score is below `scoreCutoff`, as RapidFuzz returns `None`. Which of several equally good windows is reported matches RapidFuzz exactly.

## Accent-insensitive search

Users type `caffe latte` and `jalapeno`; menus say `Caffè Latte` and `Jalapeño`. The built-in `searchFold` processor makes those exact matches:

```kotlin
extractTop("jalapeno bagel", items, keySelector = { it.name }, processor = ::searchFold)
Fuzz.ratio("caffe latte", "Caffè Latte", processor = ::searchFold)   // 100.0

stripAccents("Łódź")        // "Lodz" — the fold alone, case preserved
searchFold("  Caffè! ")     // "caffe" — fold + defaultProcess
```

For a search box, prefer `searchFoldCompact` (new in 1.1.0). `defaultProcess`, and therefore `searchFold`, turns every punctuation character into a space of its own, and those extra spaces count as differences from what a user types:

```kotlin
searchFold("Bacon, Gouda & Egg")          // "bacon  gouda   egg"
searchFoldCompact("Bacon, Gouda & Egg")   // "bacon gouda egg"

Fuzz.ratio("bacon gouda egg", "Bacon, Gouda & Egg", processor = ::searchFold)          // 90.9090909090909
Fuzz.ratio("bacon gouda egg", "Bacon, Gouda & Egg", processor = ::searchFoldCompact)   // 100.0
```

`searchFoldCompact` is a separate processor you opt into; `searchFold` still keeps the doubled spaces, so code that uses it is unaffected.

The fold is deliberately conservative: NFKD plus mark-stripping only for scripts where marks are optional (Latin/Greek/Cyrillic accents, Hebrew points, Arabic harakat), explicit folds for non-decomposable Latin letters (`ø`→`o`, `æ`→`ae`, `ß` and `ẞ`→`ss`, `ł`→`l`, …), and compatibility forms (full-width `Ｔｏｋｙｏ`→`Tokyo`, ligature `ﬁ`→`fi`). Marks that are part of the letter stay: Japanese voiced kana (`が` is not `か`), Thai and Lao vowel signs, Indic vowel signs and nuktas. Hebrew punctuation such as the maqaf hyphen is kept as punctuation, and Hangul stays composed. This is kmatch's own opt-in processor — RapidFuzz parity is untouched because no scorer folds unless you pass it. The fold table is generated (`tools/generate_fold_tables.py`, pinned to Unicode 15.0.0) and compiled into the library, so every target folds identically instead of deferring to its platform's Unicode APIs.

## Search-as-you-type scoring (experimental)

*New in 1.1.0, and the one part of the API that may still change; it needs `@OptIn(ExperimentalKmatchApi::class)`.* While someone is typing, the last word is unfinished. The RapidFuzz scorers were not designed for that: `partialRatio("lat", "chocolate")` is 100.0, because those three letters do occur in a row. `tokenPrefixRatio` compares each word of the query with the *beginnings* of the choice's words:

```kotlin
Fuzz.tokenPrefixRatio("lat", "latte")                 // 100.0
Fuzz.tokenPrefixRatio("lat", "chocolate")             // 0.0
Fuzz.tokenPrefixRatio("iced tea", "iced black tea")   // 100.0: every query word starts a word
Fuzz.tokenPrefixRatio("iced tea", "iced latte")       // 71.42857142857143: "tea" is missing, and that costs
Fuzz.tokenPrefixRatio("capu", "cappuccino")           // 75.0: typos are still tolerated

val names = listOf("Chocolate Cake", "Iced Caffè Latte", "Latte", "Iced Tea")
extractTop("ice la", names, scorer = Scorers.TokenPrefixRatio, processor = ::searchFold)
// Iced Caffè Latte 100.0, Iced Tea 60.0, ...   (the default scorer puts Iced Tea first, 71.4 to 71.3)
```

Each query word takes its best score against the equally long prefix of any word in the choice, and the result is the average over the query's words, weighted by their length. Words are separated by any Unicode whitespace. Every word of the query counts, so a choice that covers only part of a multi-word query cannot reach a high score. The query is the first argument (the scorer is not symmetric). This is kmatch's own scorer; RapidFuzz has no counterpart, so there is no parity to check, and the fuzzer verifies it against a reference written from this definition.

## Using kmatch from Swift

Android and every other Kotlin caller use the names exactly as they are written in this README. Swift sees kmatch through the framework your shared module builds, and Kotlin's Objective-C export spells a few things differently. This is the complete list for kmatch; everything not in it (every function, class, property and scorer name) is spelled as in Kotlin.

| Kotlin | Swift | Why |
|---|---|---|
| `Fuzz.ratio(a, b)` | `Fuzz.shared.ratio(s1:s2:processor:scoreCutoff:)` | A Kotlin `object` is reached through `.shared` |
| `Scorers.WeightedRatio` | `Scorers.shared.WeightedRatio` | The same |
| `extractOne(...)`, `extractTop(...)`, `extractSorted(...)`, `extractAll(...)` | `ExtractKt.extractOne(...)` and so on | Top-level functions sit on a class named after their file |
| `dedupe(...)` | `DedupeKt.dedupe(...)` | |
| `defaultProcess(s)` | `ProcessKt.defaultProcess(s:)` | |
| `stripAccents(s)`, `searchFold(s)`, `searchFoldCompact(s)` | `FoldKt.searchFold(s:)` and so on | |
| `matchingBlocks(...)`, `matchingRanges(...)` | `AlignKt.matchingRanges(query:choice:)`, `AlignKt.matchingRanges(query:choice:folding:)` | |
| `prepareChoices(...)` | `FieldsKt.prepareChoices(choices:processor:)`, `(choices:keySelector:processor:)`, `(choices:fields:processor:)` | |
| `scorer.inclusive()` | `ExtractKt.inclusive(scorer)` | An extension function takes its receiver as an argument |
| `Folding.SearchFold` | `Folding.searchFold` (also `.defaultProcess`, `.stripAccents`, `.searchFoldCompact`) | Enum cases start in lower case |
| `result.copy(...)` | `result.doCopy(...)` | `copy` is taken in Objective-C |
| `toString()`, `hashCode()`, `equals(other)` | `description()`, `hash()`, `isEqual(other)` | The usual mapping for any Kotlin class |

Three more things to know on the Swift side:

- **Every argument is passed.** Kotlin default arguments are not exported, so `processor` and `scoreCutoff` are written out, with `nil` for "none".
- **Types.** `Double?` arrives as `KotlinDouble?`, `Int` as `Int32`, `IntRange` as `KotlinIntRange`, and a `List` as a Swift array.
- **Export kmatch from your framework**, as [`samples/ios-skie`](samples/ios-skie/) does (`api(...)` on the dependency and `export(...)` in the framework block). Without the export, Kotlin exposes only the kmatch types that your own declarations mention.

```swift
import Shared   // your framework

let score = Fuzz.shared.ratio(s1: "this is a test", s2: "this is a test!", processor: nil, scoreCutoff: nil)

let fold: (String) -> String = { s in FoldKt.searchFoldCompact(s: s) }
let menu = FieldsKt.prepareChoices(choices: names, processor: fold)        // once, when the data loads
let top = menu.extractTop(query: "caffe late", limit: 5, scorer: Scorers.shared.WeightedRatio, scoreCutoff: nil)

let ranges = AlignKt.matchingRanges(query: "caffe", choice: "Caffè Latte", folding: Folding.searchFold)
```

No kmatch name collides with another on export (Kotlin marks a collision with a trailing underscore, and there is none), and no Swift name changed in this release: every declaration in the framework header of 1.0.1 is present, with the same spelling, in 1.1.0. If your app already has a type called `Field` or `Scorer`, Swift tells them apart by module (`Shared.Field`).

## How parity is verified

`tools/generate_vectors.py` pins RapidFuzz 3.14.5 and emits `GoldenVectors.kt` — 4,608 cases with the answer RapidFuzz gave: 1,680 plain scores, 2,700 `scoreCutoff` cases and 228 `partial_ratio_alignment` cases (score and positions). They cover plain ASCII, accented Latin, astral-plane characters, empty strings, strings past 64 code points, token edge cases, non-Latin scripts through `defaultProcess`, token separators that depend on the string, and cutoffs placed exactly on a score and one floating-point step either side of it. CI asserts **exact** float64 equality on every tested target and regenerates the vectors to catch drift.

Fixed vectors only pin cases someone thought of. [`tools/differential-fuzz`](tools/differential-fuzz/) covers the rest: random inputs, answered by RapidFuzz and by kmatch, compared bit for bit, about 577,000 comparisons in a default run. Its first run found two parity bugs in 1.0.0, both fixed in 1.0.1. 1.1.0 is clean over 2.2 million comparisons across four seeds, which now also cover `partial_ratio_alignment`, prepared choices against `rapidfuzz.process`, and kmatch's own additions (weighted fields, inclusive cutoffs, `tokenPrefixRatio`, the accent fold over every code point) against references written from their definitions.

`defaultProcess` and tokenization use Unicode tables probed directly from RapidFuzz's C++ backend (`tools/generate_unicode_tables.py`) rather than any host platform's Unicode APIs. The backends genuinely differ from Python's `re` module, from Java's `Character`, and from RapidFuzz's own pure-Python fallback: underscore handling, simple vs. full case mapping, and which characters separate tokens. One example kmatch reproduces: in the C++ backend a no-break space (U+00A0) separates tokens only in strings that contain a character above U+00FF, so `"Łódź\u00A0Kaliska"` is two tokens and `"Zürich\u00A0HB"` is one. The probe-derived tables make kmatch match what `pip install rapidfuzz` users actually observe.

**Known differences from the Python libraries.** Two, both deliberate and both outside the scorers:

- *Extraction keeps the cutoff at full precision.* `rapidfuzz.process` rounds `score_cutoff` to 32-bit precision before comparing, so `process.extract(..., score_cutoff=83.33333333333334)` really compares against 83.33333587646484. kmatch's `extract*` functions compare against the number you passed. Results differ only when a cutoff lies within about a millionth of a score.
- *`dedupe` is fuzzywuzzy's, not thefuzz's.* Among equally long duplicates it keeps the alphabetically first entry, as fuzzywuzzy did; current thefuzz keeps the last. And unlike both, it applies no text cleanup unless you pass a `processor`.

[VERIFICATION.md](VERIFICATION.md) holds the consumer-side evidence (the published artifact, on every environment CI can execute) and a ten-minute recipe for re-checking the parity claim yourself.

## Performance

The Hyyrö bit-parallel LCS replaces the 0.1.0 code-point DP behind the same frozen API — every output is proven unchanged by the golden vectors plus randomized equivalence tests against the DP (kept in test sources as the reference).

Measured by the in-repo benchmark (`KMATCH_BENCH=1 ./gradlew jvmTest --tests '*BenchmarkTest' --rerun`, JVM 21, median of 7 rounds, a 4-core cloud container; small numbers vary by a few tenths of a millisecond between runs):

| Workload | Before | Now | Speedup |
|---|---|---|---|
| `extractOne`, 20k choices, default scorer (`WeightedRatio`) | 57 ms (1.0.1) | 31 ms | **~1.8×** |
| `partialRatio`, short needle in 500 long texts | 9.6 ms (1.0.1) | 6.7 ms | **~1.4×** |
| `extractOne`, 20k choices, `Scorers.Ratio` | 5.5 ms (a custom scorer calling `Fuzz.ratio`) | 2.5 ms | **~2×** |
| ...the same through `prepareChoices` | | 1.6 ms | **~3.5×** |
| `extractOne`, 20k choices, `WeightedRatio`, through `prepareChoices` | 39 ms (plain `extractOne`) | 30 ms | **~1.3×** |
| LCS core of `ratio`, ~370 code points, 300 pairs | 46 ms (0.1.0 DP) | 4.4 ms | **~10×** |
| LCS core of `ratio`, ~36 code points, 2000 pairs | 4.9 ms (0.1.0 DP) | 1.9 ms | **~2.6×** |

Where the time goes:

- **Per query.** Extraction with a `Scorers` preset prepares the query once for the whole scan: its code points, its words, their sorted form, and the bit masks for both. Since 1.1.0 this covers all ten presets; 1.0.x rebuilt the masks for every choice with `TokenSetRatio`, `TokenRatio`, the two partial token-set presets and the default `WeightedRatio`, which is why the default scorer is the one that got faster. Scores are identical; only repeated work was removed.
- **Per choice.** `prepareChoices` removes what is left on the collection side: running the processor over each choice and converting it to code points, on every call. For a cheap scorer such as `Ratio` that was most of the remaining time; for `WeightedRatio` the comparisons themselves dominate.
- **Cutoffs.** `scoreCutoff` lets a comparison stop as soon as the length difference or the running count rules the result out. `extractOne` raises it to the best score found so far as it scans.

One-shot calls on short string pairs are microsecond-scale either way; if you score one query against many strings, use the `extract*` functions rather than looping over `Fuzz.ratio` yourself. Numbers are indicative, and the harness is committed so you can reproduce them on your hardware.

### vs other JVM/Kotlin libraries

Same harness (`thirdPartyComparison`), same data, each library's own API; 2,000 pairs / 20,000-choice scan, JVM 21:

| Workload | kmatch | [me.xdrop:fuzzywuzzy](https://github.com/xdrop/fuzzywuzzy) 1.4.0 | [kt-fuzzy](https://solo-studios.ca/) 0.1.0 |
|---|---|---|---|
| `ratio`, 2k pairs | **1.3 ms** | 8.8 ms (7× slower) | 29 ms (23× slower) |
| `partialRatio`, 2k pairs | **7.0 ms** | 62 ms (9× slower) | 31 ms (4× slower) |
| `extractOne`, 20k choices (WRatio) | **31 ms** | 665 ms (21× slower) | — no extraction API |

Throughput comparison only — output scales and rounding differ between libraries (kmatch is the one matching RapidFuzz bit-exactly). Both libraries are JVM-test-only dependencies of the benchmark; the shipped artifact stays zero-dependency.

## What's new in 1.1.0

A feature release. Everything in it is an addition: the API that was frozen in 1.0.0 is untouched, and the ten scorers return bit-for-bit the scores they returned in 1.0.1. Code compiled against 1.0.x links against 1.1.0 unchanged (no public signature was removed or altered), and source code keeps compiling, with the two corner cases any added declaration brings: a bare `::matchingRanges` reference with no expected type must now say which overload it means, and a file that star-imports both kmatch and another package with a class called `Field` must import one of the two by name.

### Added

| | What it is for | Where |
|---|---|---|
| `prepareChoices` | Process a collection once, search it on every keystroke | [Prepared choices](#search-the-same-collection-repeatedly-preparechoices) |
| `Field`, `FieldMatch` | Weighted fields with an optional scorer each; results say which field matched | [Weighted fields](#weighted-fields) |
| `Scorer.inclusive()` | A cutoff that keeps exactly the results with `score >= cutoff` | [Inclusive cutoffs](#inclusive-cutoffs) |
| `matchingRanges(query, choice, Folding)` | Highlight the original text when scoring went through a processor | [Highlighting](#dedupe-and-match-highlighting) |
| `Fuzz.partialRatioAlignment` | The score of `partialRatio` plus where the match is; RapidFuzz's `partial_ratio_alignment`, bit-exact | [Highlighting](#dedupe-and-match-highlighting) |
| `searchFoldCompact` | `searchFold` without the doubled spaces punctuation leaves behind | [Accent-insensitive search](#accent-insensitive-search) |
| `Fuzz.tokenPrefixRatio`, `Scorers.TokenPrefixRatio` | Scoring for unfinished words and multi-word queries. Experimental | [Search-as-you-type](#search-as-you-type-scoring-experimental) |

### What it replaces in your own code

Each addition came from a workaround that code built on 1.0.x had to carry. If you wrote one of these yourself, this is what takes its place:

| What you had to write on 1.0.x | What does it in 1.1.0 |
|---|---|
| Two extraction passes, one over names and one over tags, then multiplying the tag scores by a weight, checking the cutoff again and removing duplicate items | `prepareChoices(items, listOf(Field({ it.name }), Field({ it.tags.joinToString(" ") }, weight = 0.85)))`: one call, one result per item, the cutoff applied to the weighted score, and `field` / `rawScore` telling you which field matched |
| Your own cache of processed names, so that the menu is not cleaned up again on every keystroke | `prepareChoices(items, keySelector, processor)` once, then `extractOne` / `extractTop` / `extractSorted` / `extractAll` on the result |
| Nothing you could write: extraction with the default scorer did not reuse the query's preparation from one choice to the next | `Scorers.WeightedRatio` now prepares the query once per scan, about 1.8× faster, with no change to your code |
| Passing the cutoff minus `1e-9` and checking `score >= cutoff` again afterwards | `Scorers.Ratio.inclusive()`, on any scorer. The plain scorers keep RapidFuzz's boundary |
| No safe way to highlight a match when the text was scored through `searchFold`, because the positions referred to the folded text | `matchingRanges(query, choice, Folding.SearchFold)`: positions in the string you display |
| `searchFold` followed by your own regex to squeeze repeated spaces | `searchFoldCompact` |
| Relying on `partialRatio` inside the default scorer to rank "Latte" above "Chocolate" for the query "lat" | `Fuzz.tokenPrefixRatio` / `Scorers.TokenPrefixRatio` (experimental; kmatch's own scorer, RapidFuzz has no equivalent) |
| Avoiding `searchFold` for Japanese, Thai, Lao or Hebrew text | The fold fixes listed under [Fixed](#fixed) below |

Two of these are not exact stand-ins for what you may have had:

- **A field is one string per item.** A product with several tags is searched through its tags joined into one string, which scores the joined text; that is not the same as scoring each tag on its own and keeping the best. `Scorers.TokenSetRatio` on that field, as in [Weighted fields](#weighted-fields), is the closest to per-tag matching.
- **Fold-aware highlighting takes a `Folding`, not any function.** It covers the four built-in normalizations (`DefaultProcess`, `StripAccents`, `SearchFold`, `SearchFoldCompact`). Text scored through a processor of your own cannot be mapped back.

### Faster

- **Extraction with the default scorer is about 1.8× faster** (57 ms to 31 ms for 20,000 choices on the benchmark machine), and so are `TokenSetRatio`, `TokenRatio`, `PartialTokenSetRatio` and `PartialTokenRatio`: the query's words and bit masks are now prepared once per scan for every preset, not only for the `ratio` family.
- **`partialRatio` is about 1.4× faster on long texts.** It now follows RapidFuzz's C++ window search step for step, which evaluates fewer windows than the previous scan. The scores are the same; this is also what makes `partialRatioAlignment` report the same window RapidFuzz does.
- `prepareChoices` removes the per-keystroke cost of processing the collection ([numbers](#performance)).

### Fixed

These are the minor bugs that were listed here as planned for 1.0.2. They ship in 1.1.0 instead; there is no 1.0.2.

- **`searchFold` / `stripAccents` broke Japanese, Thai, Lao and Indic text.** A letter whose decomposition contains a mark that is part of the letter was split, and `searchFold` then turned the mark into a space: `がっこう` became `か っこう`. Such letters are now left whole. 213 code points change, among them the voiced kana, Thai and Lao `ำ`, and the Indic nukta letters.
- **`searchFold` / `stripAccents` deleted four Hebrew punctuation marks**, including the maqaf hyphen (U+05BE), which glued the words on either side together. They are kept now, and `searchFold` turns them into a space like any other punctuation: `בית־ספר` folds to two words.
- **Capital sharp s was not folded.** `ẞ` (U+1E9E) now folds to `SS`, so `STRAẞE` and `Straße` both become `strasse` under `searchFold`.
- **Multi-field `extractAll` could report a score of -1.0** when a custom `Scorer` returned NaN or a negative number and the cutoff was negative. It now behaves like the single-key form: a NaN result is dropped and a negative one is reported as it is. The built-in scorers never return either.

If you store folded text (a search index built with `searchFold`), rebuild it after upgrading when it contains any of those scripts. Nothing else changes for stored data.

### What stays the same

- Every score from `Fuzz` and from extraction, for every input. The golden vectors that pinned 1.0.1 pass unchanged.
- `searchFold` and `stripAccents` for Latin, Greek, Cyrillic, Arabic and pointed Hebrew text.
- The cutoff boundary of the plain scorers, which still mirrors RapidFuzz. `inclusive()` is opt-in.
- The two differences from the Python libraries that were under review are now documented under [How parity is verified](#how-parity-is-verified) and left as they are.

### How it was verified

- **Golden vectors: 4,380 to 4,608.** The 228 new ones pin `partialRatioAlignment` (score and positions, with and without cutoffs). All pass on JVM, JS, Wasm and Linux native.
- **Differential fuzzing: 0 mismatches in 2,216,806 comparisons** across four seeds. The fuzzer was extended to every addition: `partialRatioAlignment` and prepared choices are compared with RapidFuzz itself; weighted fields, inclusive cutoffs, `tokenPrefixRatio` and the fold (every Unicode code point) are compared with references written from their definitions; fold-aware ranges are checked for well-formedness on random input.
- **Compatibility.** The 1.0.1 test suite and the sample projects compile and pass against the new sources without modification, and a comparison of the public JVM signatures of 1.0.1 and 1.1.0 shows none removed or changed.
- **Swift.** A framework built from the 1.1.0 sources was compared, on macOS, with one built from the published 1.0.1: no declaration of the 1.0.1 header is missing or renamed, Swift code written for 1.0.1 compiles and passes against the new framework without modification, and the additions are exercised from Swift ([names](#using-kmatch-from-swift)).
- **Independent review** of the new code before release, which led to four fixes that are part of this version.

<a id="whats-new-in-101"></a>

## What was new in 1.0.1

Released on 2026-12-01 to Maven Central for all 19 targets. It is a drop-in replacement for 1.0.0: the API is unchanged, and every score is unchanged except in the two situations below, where 1.0.0 did not match RapidFuzz. Both were found by the new [differential fuzzer](tools/differential-fuzz/), which compares random inputs with RapidFuzz bit for bit.

### Fix 1: a cutoff placed on a partial-ratio score could wipe out the match

```kotlin
Fuzz.partialRatio("abbabbaabba", "bababa")                                   // 83.33333333333334
Fuzz.partialRatio("abbabbaabba", "bababa", scoreCutoff = 83.33333333333334)  // 1.0.0: 0.0    1.0.1: 83.33333333333334, as in RapidFuzz
```

- **What was wrong.** When `scoreCutoff` was within one floating-point step of the true score, the true score itself included, 1.0.0 could return 0.0 where RapidFuzz returns the score. It depended on how the particular score rounds, so most calls were never affected.
- **Which functions.** `partialRatio`, `partialTokenSortRatio`, `partialTokenSetRatio`, `partialTokenRatio`, `weightedRatio`, and every `extract*` call scoring with them. `weightedRatio` is the default extraction scorer.
- **When it showed.** Mainly when a result was fed back in as the cutoff. A fixed threshold such as 70 was only affected if an item scored exactly 70.
- **Cause.** 1.0.0 followed RapidFuzz's pure-Python fallback, which compares every candidate window on the 0-1 scale. The C++ backend, which is what `pip install rapidfuzz` users run, compares full-length windows on the 0-100 scale and prefix/suffix windows on the 0-1 scale. The two scales disagree by one floating-point step for some scores. 1.0.1 mirrors the C++ code path.
- **What did not change.** The boundary still behaves as RapidFuzz's does, quirks included (see [Scorers](#scorers)): this fix makes kmatch agree with RapidFuzz there, it does not make the boundary "always inclusive".

### Fix 2: no-break spaces did not separate words in non-Latin-1 text

```kotlin
Fuzz.tokenSortRatio("Łódź\u00A0Kaliska", "Kaliska Łódź")   // 1.0.0: 58.33333333333333    1.0.1: 100.0, as in RapidFuzz
Fuzz.tokenSortRatio("Zürich\u00A0HB", "HB Zürich")          // 66.66666666666667 in both versions, and in RapidFuzz
```

- **What was wrong.** RapidFuzz's C++ tokenizer treats the no-break space (U+00A0) and the next-line character (U+0085) as word separators only in strings that contain at least one character above U+00FF. 1.0.0 never split on them. The second example is all Latin-1, so the no-break space is correctly an ordinary character there.
- **Which functions.** `tokenSortRatio`, `tokenSetRatio`, `tokenRatio`, the three `partialToken*` scorers and `weightedRatio`, on input that has not been through a processor.
- **Who was never affected.** Anyone passing `defaultProcess` or `searchFold`, because both already turn these characters into plain spaces.
- **Cause.** The separator table was probed from RapidFuzz using narrow strings only. The generator now probes narrow and wide strings, and the tokenizer decides per input string.

### Do you need to upgrade?

Upgrading is safe for everyone, and thresholds tuned against 1.0.0 keep working. You specifically want 1.0.1 if you compute a cutoff from an earlier score, or if you score unprocessed text that can contain no-break spaces, which is common in text copied from web pages.

### How it was verified

- **Golden vectors: 3,260 to 4,380.** The new ones pin both fixes, including cutoffs placed exactly on a score and one floating-point step either side. 160 of them fail on 1.0.0. All pass on JVM, JS, Wasm, Linux native, macOS and the iOS simulator.
- **Differential fuzzing: 0 mismatches in 1,012,086 comparisons** with RapidFuzz 3.14.5 across two seeds. The same test finds 4,272 mismatches in 1.0.0's first 254,043.
- **A wider run on the release commit: 0 mismatches in a further 369,336 cases**, adding multi-field extraction, custom scorers, `dedupe`, the accent fold over every Unicode code point, strings up to 3,700 code points, and extreme cutoffs.
- **Generated files** (golden vectors, Unicode tables, fold table) regenerate byte-identical from the pinned RapidFuzz and Unicode versions.

### Also new in the repository at the time

These came with the release but are not part of the published artifact:

- [`samples/starbucks-menu`](samples/starbucks-menu/): a Compose Multiplatform app for Android and iOS that searches a real menu pulled from the web.
- [`tools/differential-fuzz`](tools/differential-fuzz/): the fuzzer that found both bugs.
- [CHANGELOG.md](CHANGELOG.md), covering every release.
- `ReadmeSnippetsTest`, which compiles and asserts the README's examples so they cannot drift from the code.

## Release history and roadmap

Full notes for every release are in [CHANGELOG.md](CHANGELOG.md).

- ✅ **0.1.0–0.2.0** (development milestones, never published) — parity core, then the bit-parallel performance core.
- ✅ **0.3.0** (first release on Maven Central) — generic extraction, `dedupe`, `matchingRanges`, published benchmarks, playground, API docs.
- ✅ **0.3.1** (released) — JVM artifact targets Java 8 bytecode, so it loads on any JVM from 8 up.
- ✅ **1.0.0** (released) — API freeze, closing the early-adopter feedback round: built-in accent folding (`searchFold`, `stripAccents`) and multi-field extraction (`keySelectors`, best field wins) shipped. The prepared-query cache stays internal (extraction uses it automatically) and lazy `Sequence` extraction is deferred — both can be added later without breaking anything, which is the test an API freeze has to pass.
- ✅ **1.0.1** (released 2026-12-01) — two RapidFuzz parity fixes found by differential fuzzing: cutoffs placed on a partial-ratio score, and no-break spaces as word separators in non-Latin-1 text. No API change. Details in [What was new in 1.0.1](#what-was-new-in-101).
- ✅ **1.1.0** (released 2026-12-02, current) — the search-box release: prepared choices, weighted fields, inclusive cutoffs, fold-aware highlighting, `partialRatioAlignment`, `searchFoldCompact`, the experimental `tokenPrefixRatio`, extraction about 1.8× faster with the default scorer, and the accent-fold fixes that had been planned for 1.0.2. Additive only. Details in [What's new in 1.1.0](#whats-new-in-110).
- **After that (1.x candidates, additive only)** — settling `tokenPrefixRatio` so it can leave experimental, lazy `Sequence` extraction, a prepared form for the unweighted `keySelectors` overloads, parallel scans for very large collections. Driven by adopter feedback: [open an issue](https://github.com/likhithsj/kmatch/issues).

## Samples

| Folder | Shows |
|---|---|
| [`samples/starbucks-menu`](samples/starbucks-menu/) | A complete Compose Multiplatform app for Android and iOS. Pulls the Starbucks® menu from the web (with a bundled snapshot for offline start) and searches ~310 products with typo tolerance, accent folding, nicknames, and a soft category boost. Shows per-key-type weights and a second scorer for nicknames on top of `extractAll`. |
| [`samples/menu-search`](samples/menu-search/) | Integrating with an app-shaped model: category tree + keyword aliases, one `extractTop` call, holiday-boost ranking, old-vs-new comparison tests. **Start here if you're integrating.** |
| [`samples/migrate-fuzzywuzzy`](samples/migrate-fuzzywuzzy/) | Migrating off `me.xdrop:fuzzywuzzy` behind the same interactor signature, with the identity-bug evidence and a migration checklist. |
| [`samples/ios-skie`](samples/ios-skie/) | Calling kmatch from Swift through SKIE, with assertions. |
| [`samples/consumer-check`](samples/consumer-check/) + [`-android`](samples/consumer-check-android/) | The consumers of the *published* artifact behind [VERIFICATION.md](VERIFICATION.md): tests executed on 13 environments (JVM on Java 8, 11, 17 and 21, Android, JS, Wasm, Linux, Windows, macOS, and the iOS, watchOS and tvOS simulators). |

## Building and testing

```bash
./gradlew jvmTest                                   # fastest full check: all 4,608 golden vectors plus the unit tests
./gradlew jsNodeTest wasmJsNodeTest linuxX64Test    # the other targets CI runs on Linux
./gradlew build iosSimulatorArm64Test macosArm64Test   # everything, on a Mac

pip install rapidfuzz==3.14.5
python3 tools/generate_vectors.py && python3 tools/generate_unicode_tables.py   # regenerate from RapidFuzz; must leave no git diff
tools/differential-fuzz/run.sh                      # random comparison against RapidFuzz; must report 0 mismatches (use Python 3.12 to include the fold checks)
```

The generated files (`GoldenVectors.kt`, `UnicodeTables.kt`, `FoldTables.kt`) are committed and must never be edited by hand: change the generator, rerun it, commit both. Any change under `src/commonMain` should pass the differential fuzzer before it is released, because it finds what fixed vectors cannot. Each sample is its own Gradle build and reuses the root wrapper, for example `cd samples/menu-search && ../../gradlew -p . test`.

## More documentation

- [CHANGELOG.md](CHANGELOG.md) — what changed in each release.

- [docs/learn/](docs/learn/) — the seven-part guided tour of the codebase.
- [VERIFICATION.md](VERIFICATION.md) — consumer-side evidence and how to re-check parity yourself.
- [tools/differential-fuzz/](tools/differential-fuzz/) — the fuzzer that compares kmatch with RapidFuzz on random inputs.
- [RELEASING.md](RELEASING.md) — how a version gets to Maven Central.
- [API reference](https://likhithsj.github.io/kmatch/api/) and the [playground](https://likhithsj.github.io/kmatch/).

## License

[MIT](LICENSE)
