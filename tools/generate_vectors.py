#!/usr/bin/env python3
"""Generates GoldenVectors.kt from a pinned RapidFuzz version.

Every (s1, s2) pair is scored by every Layer-1 scorer, both without a
processor and with utils.default_process, and the exact float64 results
(plus, for partial_ratio_alignment, the matched positions) are
emitted as a Kotlin source file in commonTest. Generating source rather than a
JSON resource sidesteps resource-loading differences across Native targets.
The file is committed; CI regenerates it and fails on drift.

Usage: python3 tools/generate_vectors.py
"""

from __future__ import annotations

import math
import sys
from pathlib import Path

PIN = "3.14.5"
OUT = Path(__file__).resolve().parent.parent / (
    "src/commonTest/kotlin/io/github/likhithsj/kmatch/GoldenVectors.kt"
)

# Coverage classes from the design doc: plain ASCII; accented Latin; astral
# plane; empty/single-character; > 64 code points (exercises the future block
# path); token edge cases; non-Latin scripts; length ratios that hit every
# WRatio branch (< 1.5, 1.5-8, > 8); equal lengths (partial_ratio second pass).
PAIRS: list[tuple[str, str]] = [
    # plain ASCII / fuzzywuzzy canon
    ("this is a test", "this is a test!"),
    ("fuzzy wuzzy was a bear", "wuzzy fuzzy was a bear"),
    ("fuzzy was a bear", "fuzzy fuzzy was a bear"),
    ("fuzzy was a bear but not a dog", "fuzzy was a bear"),
    ("fuzzy was a bear but not a dog", "fuzzy was a bear but not a cat"),
    ("myself", "me"),
    ("New York Mets", "New York Meats"),
    ("mariners vs angels", "los angeles angels of anaheim vs seattle mariners"),
    ("Sirhan, Sirhan", "Sirhan"),
    ("HELLO WORLD", "hello world"),
    ("a certain string", "cetain"),
    ("lewenstein", "levenshtein"),
    ("abcd", "dcba"),
    ("kitten", "sitting"),
    # empty / single character
    ("", ""),
    ("", "a"),
    ("a", ""),
    ("a", "a"),
    ("a", "b"),
    (" ", " "),
    (" ", "a"),
    ("!", "?"),
    # equal lengths (partial_ratio tries both directions)
    ("abcdefg", "gfedcba"),
    ("square", "sqrare"),
    ("stress", "tresss"),
    # accented Latin
    ("café", "cafe"),
    ("Café Crème", "cafe creme"),
    ("Müller Straße", "Mueller Strasse"),
    ("naïve café münchen", "naive cafe munchen"),
    ("père Noël", "pere noel"),
    # astral plane: emoji, math alphanumerics, rare CJK
    ("😀😃😄", "😀😄😃"),
    ("hello 😀", "hello 😃"),
    ("🚀 launch", "launch 🚀"),
    ("𝕳𝖊𝖑𝖑𝖔 world", "hello world"),
    ("𠜎𠜱𠝹", "𠜎𠝹"),
    ("👨‍👩‍👧‍👦 family", "family 👨‍👩‍👧‍👦"),
    # > 64 code points
    (
        "the quick brown fox jumps over the lazy dog while the cat watches from the warm windowsill",
        "the quick brown fox jumped over the lazy dogs while a cat watched from the windowsill",
    ),
    (
        "pack my box with five dozen liquor jugs and then pack another box with six dozen wine bottles",
        "pack my box with five dozen liquor jugs",
    ),
    ("ab" * 40, "ba" * 40),
    ("x" * 70, "x" * 65 + "y" * 5),
    # token edge cases
    ("fuzzy fuzzy fuzzy", "fuzzy"),
    ("a---b!!! c???", "a b c"),
    ("a  b   c", "a b c"),
    ("a\tb\nc", "a b c"),
    ("  leading and trailing  ", "leading and trailing"),
    ("snake_case_name", "snake case name"),
    ("word", "word word word word"),
    ("a b", "b a"),
    ("a b c", "a b c"),  # NBSP is not a separator
    ("a b c", "a b c"),  # figure space is a separator
    ("a　b", "a b"),  # ideographic space
    # non-Latin scripts
    ("Москва Россия", "москва россия"),
    ("ΑΘΗΝΑ", "αθηνα"),
    ("ΟΔΥΣΣΕΥΣ", "οδυσσευς"),
    ("東京都渋谷区", "東京都渋谷"),
    ("こんにちは世界", "こんにちは"),
    ("안녕하세요 세계", "안녕하세요"),
    ("مرحبا بالعالم", "مرحبا"),
    ("שלום עולם", "שלום"),
    ("नमस्ते दुनिया", "नमस्ते"),
    ("İstanbul", "istanbul"),
    ("ısparta ISPARTA", "isparta"),
    ("straße", "STRASSE"),
    ("groß", "GROẞ"),
    # numeric / symbol word characters
    ("x²+y³", "x2 y3"),
    ("Ⅻ chapter", "xii chapter"),
    ("½ cup", "1/2 cup"),
    # WRatio length-ratio branches: 1.5 <= ratio <= 8 and ratio > 8
    ("cat", "the cat sat on the mat"),
    ("hello", "hello world this is a somewhat longer sentence"),
    ("ab", "the quick brown fox jumps over the lazy dog and keeps running"),
    ("x", "yyyyyyyyy"),
    # mixed script and emoji soup
    ("naïve 東京 😀 test", "naive 東京 😀 test!"),
    ("Grüße aus München 🍺", "gruesse aus muenchen"),
    # token separators that depend on the string's storage width: the C++
    # backend splits on NBSP (U+00A0) and NEL (U+0085) only inside strings
    # that hold a code point above U+00FF (decided per string, not per pair)
    ("\u0141\u00f3d\u017a\u00a0Kaliska", "Kaliska \u0141\u00f3d\u017a"),  # wide: NBSP splits
    ("Z\u00fcrich\u00a0HB", "HB Z\u00fcrich"),  # all <= U+00FF: NBSP is an ordinary character
    ("price\u00a0\u20ac5", "\u20ac5 price"),
    ("caf\u00e9\u00a0noir", "noir caf\u00e9"),
    ("b\u00a0a \u0100", "a b \u0100"),
    ("b\u0085a \u0100", "a b \u0100"),
    ("b\u00a0a \u0100", "a b"),  # only s1 is wide
    ("b\u00a0a", "a b \u0100"),  # only s2 is wide
    ("\u65e5\u672c\u00a0\u6771\u4eac", "\u6771\u4eac \u65e5\u672c"),
    ("new\u00a0york \U0001F5FD", "york new \U0001F5FD"),
    ("line one\u0085line two \u2014 end", "end \u2014 line two line one"),
]

# Strings whose defaultProcess output is verified directly.
PROCESS_INPUTS: list[str] = [
    "",
    "   ",
    "Hello, World!",
    "  spaces  everywhere  ",
    "snake_case_name",
    "ΑΣ ΟΔΥΣΣΕΥΣ Σ",
    "İstanbul ISPARTA ı",
    "GROẞ straße",
    "x²+y³=z⁴",
    "Ⅻ Ⅶ ⅲ",
    "a b c　d",
    "😀 emoji! 🚀",
    "𝕳𝖊𝖑𝖑𝖔 𝕎𝕠𝕣𝕝𝕕",
    "東京都渋谷区1丁目",
    "Москва, Россия!",
    "مرحبا بالعالم",
    "a\tb\nc\rd",
    "١٢٣ ٤٥٦",  # Arabic-Indic digits
    "'quotes' \"and\" $dollars$ 100%",
]

# Cutoff coverage: scorers must honor score_cutoff through every early-exit
# and internal-chaining path. Includes cutoffs just under and over raw
# scores, cutoffs in (95, 100] that WRatio's /0.95 chaining pushes above 100
# internally, and outright > 100 cutoffs where the C++ backend returns 0
# no matter the raw score. This class of case is what catches a cutoff
# bypass in an early `return 100` branch.
CUTOFF_PAIRS: list[tuple[str, str]] = [
    ("hello world", "hello world xy"),  # WRatio 95.0 via token-subset path
    ("a b", "a b c"),  # token_set subset early-return 100
    ("this is a test", "this is a test!"),
    ("", ""),
    ("", "abc"),
    ("cat", "the cat sat on the mat"),  # 1.5 <= len ratio <= 8
    ("ab", "the quick brown fox jumps over the lazy dog and keeps running"),  # > 8
    ("fuzzy wuzzy was a bear", "wuzzy fuzzy was a bear"),
    ("\U0001F600\U0001F603\U0001F604", "\U0001F600\U0001F604\U0001F603"),
    ("stra\u00dfe", "STRASSE"),
]
CUTOFFS = [0.0, 30.0, 70.0, 90.0, 95.5, 96.0, 99.0, 100.0, 150.0]

# Boundary coverage: each pair is scored with the cutoff set to its own exact
# score and to the doubles one ulp above and below it. This is where the
# backend's choice of comparison scale shows: partial_ratio gates full-length
# windows on the 0-100 scale but prefix/suffix windows on the 0-1 scale, so a
# score can survive a cutoff one ulp ABOVE it, and "use my last score as the
# cutoff" must keep the match. Every pair here failed against an
# implementation that compared on a single scale.
BOUNDARY_PAIRS: list[tuple[str, str]] = [
    ("abbabbaabba", "bababa"),  # partial_ratio 83.33333333333334, WRatio 75.00000000000001
    ("aaaacabaaac", "babccb"),
    ("ccabaccc", "aabbabc"),
    ("bbcbcbcaa", "bbcbbb"),
    ("eaebehhhh", "ebgaaafe"),
    ("accacac", "bcaaacbccb"),
    ("bcacbb", "bbbbccbcbc"),
    ("caccbbbbb", "bbbcabcaa"),
    ("babbababaabb", "abbbbaaab"),
    ("\u00e3a\u00e1a\u00e5\u00e1\u00e2\u00e3\u00e0\u00e5\u00e0\u00e0\u00e3\u00e5", "\u00e1\u00e2\u00e3\u00e0\u00e3\u00e5"),
    # past 64 code points (blocked bit-parallel path)
    (
        "gabfeeffegghhffgccheeghaehfhchchcdfbfcggeedahfbehghagehcfcdgbbfchhchcadgfeheagbdafgedegf",
        "ebfaedbeaefbgheefchabghfahdcfcdhcefddahehhhfggbdfafbghfcdbehhhfhbhebcgbcgbgdcabbbfbf",
    ),
    (
        "hcacbhcbhgbbaecbcdgbcdfbddhghcbhdghhdeghddbchdffhhddeaegdcecchabdgdgfacbhgddaabfhhdfddfchhcbfhacegehbegfhdabeddhgcfd",
        "ghddbchdffhhddeaegdcecchabdgdgfacbhgddaabfhhdfddfchhcbfhacegehbezfhda",
    ),
    # ordinary strings, so the everyday path is pinned at the boundary too
    ("new york mets", "the wonderful new york mets of queens"),
    ("this is a test", "this is a new test!!"),
    ("mariners vs angels", "los angeles angels of anaheim vs seattle mariners"),
]

SCORERS = [
    "ratio",
    "partial_ratio",
    "token_sort_ratio",
    "token_set_ratio",
    "token_ratio",
    "partial_token_sort_ratio",
    "partial_token_set_ratio",
    "partial_token_ratio",
    "WRatio",
    "QRatio",
]


def kt_escape(s: str) -> str:
    """Escapes a Python string as a Kotlin string literal body (ASCII-only,
    astral characters as surrogate pairs)."""
    out = []
    for ch in s:
        cp = ord(ch)
        if ch == "\\":
            out.append("\\\\")
        elif ch == '"':
            out.append('\\"')
        elif ch == "$":
            out.append("\\$")
        elif 0x20 <= cp < 0x7F:
            out.append(ch)
        elif cp > 0xFFFF:
            v = cp - 0x10000
            out.append(f"\\u{0xD800 + (v >> 10):04X}\\u{0xDC00 + (v & 0x3FF):04X}")
        else:
            out.append(f"\\u{cp:04X}")
    return "".join(out)


def main() -> None:
    import rapidfuzz
    from rapidfuzz import fuzz, utils

    if rapidfuzz.__version__ != PIN:
        sys.exit(
            f"rapidfuzz {rapidfuzz.__version__} installed but {PIN} required; "
            f"run: pip install rapidfuzz=={PIN}"
        )

    scorer_fns = {name: getattr(fuzz, name) for name in SCORERS}

    cases: list[str] = []
    for s1, s2 in PAIRS:
        for name in SCORERS:
            fn = scorer_fns[name]
            for processed in (False, True):
                processor = utils.default_process if processed else None
                expected = fn(s1, s2, processor=processor)
                cases.append(
                    f'GoldenCase("{kt_escape(s1)}", "{kt_escape(s2)}", '
                    f'"{name}", {str(processed).lower()}, {expected!r})'
                )

    cutoff_cases: list[str] = []
    for s1, s2 in CUTOFF_PAIRS:
        for name in SCORERS:
            fn = scorer_fns[name]
            for processed in (False, True):
                processor = utils.default_process if processed else None
                for cutoff in CUTOFFS:
                    expected = fn(s1, s2, processor=processor, score_cutoff=cutoff)
                    cutoff_cases.append(
                        f'CutoffCase("{kt_escape(s1)}", "{kt_escape(s2)}", '
                        f'"{name}", {str(processed).lower()}, {cutoff!r}, {expected!r})'
                    )

    boundary_count = 0
    for s1, s2 in BOUNDARY_PAIRS:
        for name in SCORERS:
            fn = scorer_fns[name]
            for processed in (False, True):
                processor = utils.default_process if processed else None
                base = fn(s1, s2, processor=processor)
                for cutoff in (base, math.nextafter(base, math.inf), math.nextafter(base, -math.inf)):
                    expected = fn(s1, s2, processor=processor, score_cutoff=cutoff)
                    cutoff_cases.append(
                        f'CutoffCase("{kt_escape(s1)}", "{kt_escape(s2)}", '
                        f'"{name}", {str(processed).lower()}, {cutoff!r}, {expected!r})'
                    )
                    boundary_count += 1

    # partial_ratio_alignment: where the match was found, not just its score.
    # RapidFuzz reports positions in code points; kmatch reports them as
    # String indices, so they are converted to UTF-16 units here.
    def utf16(text: str, index: int) -> int:
        return len(text[:index].encode("utf-16-le")) // 2

    alignment_cases: list[str] = []

    def add_alignment(s1: str, s2: str, processed: bool, cutoff: float | None) -> None:
        processor = utils.default_process if processed else None
        a, b = (processor(s1), processor(s2)) if processor else (s1, s2)
        r = fuzz.partial_ratio_alignment(s1, s2, processor=processor, score_cutoff=cutoff)
        expected = (
            "null"
            if r is None
            else f"ScoreAlignment({r.score!r}, {utf16(a, r.src_start)}, {utf16(a, r.src_end)}, "
            f"{utf16(b, r.dest_start)}, {utf16(b, r.dest_end)})"
        )
        alignment_cases.append(
            f'AlignmentCase("{kt_escape(s1)}", "{kt_escape(s2)}", {str(processed).lower()}, '
            f'{"null" if cutoff is None else repr(cutoff)}, {expected})'
        )

    for s1, s2 in PAIRS:
        for processed in (False, True):
            add_alignment(s1, s2, processed, None)
    for s1, s2 in BOUNDARY_PAIRS:
        for processed in (False, True):
            base = fuzz.partial_ratio(s1, s2, processor=utils.default_process if processed else None)
            for cutoff in (base, math.nextafter(base, math.inf)):
                add_alignment(s1, s2, processed, cutoff)

    process_cases = [
        f'ProcessCase("{kt_escape(s)}", "{kt_escape(utils.default_process(s))}")'
        for s in PROCESS_INPUTS
    ]

    chunk = 200
    chunk_fns = []
    add_alls = []
    for i in range(0, len(cases), chunk):
        n = i // chunk
        body = ",\n    ".join(cases[i : i + chunk])
        chunk_fns.append(
            f"private fun goldenCases{n}(): List<GoldenCase> = listOf(\n    {body},\n)\n"
        )
        add_alls.append(f"    addAll(goldenCases{n}())")

    cutoff_chunk_fns = []
    cutoff_add_alls = []
    for i in range(0, len(cutoff_cases), chunk):
        n = i // chunk
        body = ",\n    ".join(cutoff_cases[i : i + chunk])
        cutoff_chunk_fns.append(
            f"private fun cutoffCases{n}(): List<CutoffCase> = listOf(\n    {body},\n)\n"
        )
        cutoff_add_alls.append(f"    addAll(cutoffCases{n}())")

    alignment_chunk_fns = []
    alignment_add_alls = []
    for i in range(0, len(alignment_cases), chunk):
        n = i // chunk
        body = ",\n    ".join(alignment_cases[i : i + chunk])
        alignment_chunk_fns.append(
            f"private fun alignmentCases{n}(): List<AlignmentCase> = listOf(\n    {body},\n)\n"
        )
        alignment_add_alls.append(f"    addAll(alignmentCases{n}())")

    process_body = ",\n    ".join(process_cases)

    OUT.write_text(
        f"""\
// GENERATED FILE -- DO NOT EDIT.
// Produced by tools/generate_vectors.py against rapidfuzz=={PIN}.
// {len(cases)} scorer cases over {len(PAIRS)} string pairs,
// {len(cutoff_cases)} score_cutoff cases ({len(cutoff_cases) - boundary_count} fixed-cutoff over {len(CUTOFF_PAIRS)} pairs,
// {boundary_count} exact-score/one-ulp boundary over {len(BOUNDARY_PAIRS)} pairs),
// {len(alignment_cases)} partial_ratio_alignment cases, plus
// {len(process_cases)} defaultProcess cases. CI regenerates this file and
// fails on drift.
package io.github.likhithsj.kmatch

internal class GoldenCase(
    val s1: String,
    val s2: String,
    val scorer: String,
    val processed: Boolean,
    val expected: Double,
)

internal class CutoffCase(
    val s1: String,
    val s2: String,
    val scorer: String,
    val processed: Boolean,
    val cutoff: Double,
    val expected: Double,
)

/** [expected] is null where RapidFuzz returns None (score below the cutoff). */
internal class AlignmentCase(
    val s1: String,
    val s2: String,
    val processed: Boolean,
    val cutoff: Double?,
    val expected: ScoreAlignment?,
)

internal class ProcessCase(val input: String, val expected: String)

{"".join(chunk_fns)}
internal val GOLDEN_CASES: List<GoldenCase> = buildList {{
{chr(10).join(add_alls)}
}}

{"".join(cutoff_chunk_fns)}
internal val CUTOFF_CASES: List<CutoffCase> = buildList {{
{chr(10).join(cutoff_add_alls)}
}}

{"".join(alignment_chunk_fns)}
internal val ALIGNMENT_CASES: List<AlignmentCase> = buildList {{
{chr(10).join(alignment_add_alls)}
}}

internal val PROCESS_CASES: List<ProcessCase> = listOf(
    {process_body},
)
"""
    )
    print(
        f"wrote {OUT} ({len(cases)} cases, {len(cutoff_cases)} cutoff cases, "
        f"{len(alignment_cases)} alignment cases, {len(process_cases)} process cases)"
    )


if __name__ == "__main__":
    main()
