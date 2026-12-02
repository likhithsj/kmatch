# Module kmatch

Fast, RapidFuzz-compatible fuzzy string matching for Kotlin Multiplatform.

Every scorer in [io.github.likhithsj.kmatch.Fuzz] returns exactly what the
corresponding `rapidfuzz.fuzz` function returns (0–100 scale, `Double`),
verified against golden vectors generated from a pinned RapidFuzz version.
Extraction ([io.github.likhithsj.kmatch.extractOne] and friends) scans
collections with bit-parallel edit distance, preparing the query once per
scan; [io.github.likhithsj.kmatch.prepareChoices] prepares the collection
once as well, for search-as-you-type.

# Package io.github.likhithsj.kmatch

Scorers, extraction, dedupe, match highlighting, and accent folding. Start
with [Fuzz] for pairwise scores, [extractOne] for collection search (its
`keySelectors` overloads score several fields per item and keep the best),
[prepareChoices] for a collection that is searched repeatedly (with [Field]
for weighted fields), [dedupe] for collapsing near-duplicates,
[matchingRanges] for highlighting why a choice matched (pass a [Folding] when
the text was scored through a processor), and [searchFold] or
[searchFoldCompact] as the processor for accent-insensitive search.
[inclusive] turns any [Scorer] into one whose cutoff keeps exactly the
results with `score >= scoreCutoff`.

Everything here has been stable since 1.0.0 or was added since without
changing what existed; the only exception is API marked
[ExperimentalKmatchApi].
