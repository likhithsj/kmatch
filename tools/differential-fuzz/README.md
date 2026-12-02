# Differential fuzz against RapidFuzz

The golden vectors (`tools/generate_vectors.py`) pin a fixed set of known
cases. This tool hunts for unknown ones: it generates random inputs, asks the
pinned RapidFuzz (C++ backend) for the answers, runs the same inputs through
kmatch, and compares **bit for bit**.

```bash
pip install rapidfuzz==3.14.5
tools/differential-fuzz/run.sh                 # 3,000 pairs, seed 1, this working tree
tools/differential-fuzz/run.sh 9000 777        # more pairs, another seed
KMATCH_VERSION=1.1.0 tools/differential-fuzz/run.sh   # a published artifact instead (1.1.0 or later)
```

Use Python 3.12 for a complete run. The accent-fold checks need the Unicode
version the fold table is pinned to (15.0.0, which is Python 3.12's); under
any other Python 3 they are skipped with a notice and everything else runs.

A default run is about 577,000 comparisons. What it checks, and
against what:

| Checked | Against |
|---|---|
| The ten scorers, raw and with `default_process`, at six cutoffs per pair | RapidFuzz, bit for bit |
| `partialRatioAlignment`: score and positions | RapidFuzz `partial_ratio_alignment` |
| `defaultProcess` for every Unicode code point | RapidFuzz `utils.default_process` |
| `extractOne` / `extractTop` / `extractAll`, also through a custom scorer and through `prepareChoices` | `rapidfuzz.process` |
| Multi-field extraction, weighted fields, inclusive cutoffs, `dedupe`, `tokenPrefixRatio` | A reference written in the generator from the documented definition, using RapidFuzz for the underlying scores |
| `stripAccents`, `searchFold`, `searchFoldCompact` for every code point and on random mixed-script text | `tools/generate_fold_tables.py`'s own fold function |
| `matchingBlocks` and fold-aware `matchingRanges` | Properties (no oracle): a valid alignment of the right length; well-formed, ordered ranges that never split a surrogate pair |

The second half of the table is kmatch's own API, which RapidFuzz does not
have. Those checks cannot prove the definition is the right one; they prove
that every target computes what the documentation says.

What the generator leans on, because that is where ports go wrong:

- **Cutoffs at the boundary.** Every (pair, scorer) is run with the cutoff set
  to its own exact score and to the doubles one ulp above and below it, plus
  two more drawn from round numbers, random values and extremes (negative,
  just above 100).
- **Every token separator**, including the ones whose behavior depends on the
  string (NBSP and NEL separate only in strings holding a code point above
  U+00FF) and look-alikes that are not separators (ZWSP, BOM).
- **Block boundaries**: lengths around 64 and 128 code points, where the
  bit-parallel core switches from one machine word to several, and strings of
  a few thousand code points.
- **Shapes**: needle-in-haystack, equal lengths (partial ratio runs both
  directions), shuffled and subsetted token lists, empty and whitespace-only
  strings, astral-plane characters, combining marks.

## History

Its first run, against the published 1.0.0, found two parity bugs that 3,260
fixed vectors had not: `partialRatio` (and everything built on it) returning 0
when the cutoff was exactly the true score, and token scorers not splitting on
NBSP in strings with non-Latin-1 characters. Both are fixed in 1.0.1 and both now have
golden vectors. To reproduce them, run the fuzzer as it was at that release:
`git checkout v1.0.1 && KMATCH_VERSION=1.0.0 tools/differential-fuzz/run.sh`.

For 1.1.0 the fuzzer was extended to the new API (the table above) before the
release, and the release sources are clean over 2,216,806 comparisons across
four seeds. Because the runner now calls API that 1.0.x does not have, it
builds against 1.1.0 and later only.

The oracle must be RapidFuzz's **C++** backend (the generator refuses to run
on the pure-Python fallback): the two backends disagree with each other in
exactly these corners, and the C++ one is what `pip install rapidfuzz` users
observe.
