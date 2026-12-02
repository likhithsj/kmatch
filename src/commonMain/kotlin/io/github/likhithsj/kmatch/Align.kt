package io.github.likhithsj.kmatch

import kotlin.experimental.ExperimentalObjCName
import kotlin.native.ObjCName

/*
 * Alignment recovery for match highlighting.
 *
 * The matched segments of one optimal indel alignment (equivalently, one
 * longest common subsequence) are recovered with Hirschberg's divide-and-
 * conquer: O(len1 * len2) time but only linear memory, so long inputs are
 * safe. Alignment runs on code points; the public API reports UTF-16 char
 * indices, directly usable with substring / AnnotatedString highlighting.
 *
 * When several optimal alignments exist, the one found is deterministic but
 * otherwise unspecified -- like RapidFuzz's editops, callers must not depend
 * on which optimal alignment is chosen.
 */

/**
 * A maximal run of consecutive code points matched between the two strings:
 * `s1.substring(aStart, aStart + length) == s2.substring(bStart, bStart + length)`.
 *
 * Indices and [length] are UTF-16 char units into the original strings (the
 * matched text is identical in both, so its char length is too).
 */
public data class MatchingBlock(
    val aStart: Int,
    val bStart: Int,
    val length: Int,
)

/**
 * The matched segments of one optimal indel alignment between [s1] and [s2],
 * as maximal [MatchingBlock]s in ascending position order.
 *
 * The blocks cover exactly the longest common subsequence: deleting
 * everything outside them turns both strings into the same string. Useful
 * with [Fuzz.ratio]-style scores to show *why* two strings matched.
 */
public fun matchingBlocks(s1: String, s2: String): List<MatchingBlock> {
    val a = s1.toCodePoints()
    val b = s2.toCodePoints()
    if (a.isEmpty() || b.isEmpty()) return emptyList()

    val pairs = ArrayList<Int>() // flattened (i, j) matched cp index pairs
    hirschberg(a, 0, a.size, b, 0, b.size, pairs)

    // Char offset of each code point index (prefix sums of char widths).
    val offA = charOffsets(a)
    val offB = charOffsets(b)

    // Merge consecutive diagonal pairs into maximal blocks.
    val blocks = ArrayList<MatchingBlock>()
    var k = 0
    while (k < pairs.size) {
        val i0 = pairs[k]
        val j0 = pairs[k + 1]
        var len = 1
        while (k + 2 < pairs.size && pairs[k + 2] == i0 + len && pairs[k + 3] == j0 + len) {
            len++
            k += 2
        }
        blocks.add(MatchingBlock(offA[i0], offB[j0], offA[i0 + len] - offA[i0]))
        k += 2
    }
    return blocks
}

/**
 * The portions of [choice] matched by one optimal indel alignment against
 * [query], as char-index ranges in ascending order -- the highlighting
 * companion to extraction:
 *
 * ```kotlin
 * val ranges = matchingRanges("new york", best.choice)
 * // bold choice.substring(r.first, r.last + 1) for each range
 * ```
 */
public fun matchingRanges(query: String, choice: String): List<IntRange> =
    matchingBlocks(query, choice).map { it.bStart until it.bStart + it.length }

/**
 * A text normalization that [matchingRanges] can see through: it matches on
 * the normalized text, the way the scorer did, and reports positions in the
 * original string.
 */
@OptIn(ExperimentalObjCName::class)
public enum class Folding {
    /** [defaultProcess]: lowercase, punctuation to spaces, trimmed. */
    @ObjCName("defaultProcess")
    DefaultProcess,

    /** [stripAccents]: accents and compatibility forms folded, case kept. */
    @ObjCName("stripAccents")
    StripAccents,

    /** [searchFold]: [stripAccents] then [defaultProcess]. */
    @ObjCName("searchFold")
    SearchFold,

    /** [searchFoldCompact]: [searchFold] with runs of spaces collapsed. */
    @ObjCName("searchFoldCompact")
    SearchFoldCompact,
}

/**
 * [matchingRanges] for text that was scored through a processor: the match
 * is found on the folded strings, and the ranges come back as char indices
 * into the ORIGINAL [choice], ready for highlighting what is on screen.
 *
 * ```kotlin
 * matchingRanges("caffe", "Caffè Latte", Folding.SearchFold)    // [0..4]: "Caffè"
 * matchingRanges("strasse", "Straße 12", Folding.SearchFold)    // [0..5]: "Straße"
 * ```
 *
 * The plain two-argument [matchingRanges] cannot do this: run on the folded
 * strings it returns positions in the folded text (`"Straße"` folds to seven
 * characters, not six), and run on the originals it misses every accented
 * letter. Pass the [Folding] that corresponds to the processor used for
 * scoring. An accent the fold removed is highlighted together with its base
 * letter, and punctuation between two matched words is included so that a
 * match reads as one stretch.
 */
public fun matchingRanges(query: String, choice: String, folding: Folding): List<IntRange> {
    val original = choice.toCodePoints()
    if (original.isEmpty()) return emptyList()
    val foldedQuery = when (folding) {
        Folding.DefaultProcess -> defaultProcess(query)
        Folding.StripAccents -> stripAccents(query)
        Folding.SearchFold -> searchFold(query)
        Folding.SearchFoldCompact -> searchFoldCompact(query)
    }.toCodePoints()
    if (foldedQuery.isEmpty()) return emptyList()

    val mapped = OriginMap.of(original, folding)
    if (mapped.size == 0) return emptyList()

    val pairs = ArrayList<Int>()
    hirschberg(foldedQuery, 0, foldedQuery.size, mapped.codePoints, 0, mapped.size, pairs)

    // Many alignments are equally long ("caffe" fits "caffe latte" with the
    // last e on "caffe" or on "latte"). For highlighting, the one in fewest
    // pieces reads best: take the common subsequence that was found and lay
    // it into the choice as far left, and as far right, as it goes; keep
    // whichever falls into fewer pieces.
    val common = IntArray(pairs.size / 2) { foldedQuery[pairs[2 * it]] }
    val positions = fewestPieces(common, mapped.codePoints, mapped.size)

    val matched = BooleanArray(original.size)
    for (position in positions) matched[mapped.origin[position]] = true
    // An accent the fold deleted belongs to the letter before it.
    for (i in 1 until original.size) {
        if (mapped.deletedByFold[i] && matched[i - 1]) matched[i] = true
    }
    // Separators (spaces, punctuation that became a space, characters that
    // vanished in processing) lying between two matched characters are part
    // of the stretch: "Bacon, Gouda" for the query "bacon gouda" is one range.
    var i = 0
    while (i < original.size) {
        if (!matched[i] && mapped.separator[i] && i > 0 && matched[i - 1]) {
            var j = i
            while (j < original.size && !matched[j] && mapped.separator[j]) j++
            if (j < original.size && matched[j]) for (m in i until j) matched[m] = true
            i = j
        } else {
            i++
        }
    }

    val offsets = charOffsets(original)
    val ranges = ArrayList<IntRange>()
    var start = -1
    for (n in 0..original.size) {
        val on = n < original.size && matched[n]
        if (on && start == -1) start = n
        if (!on && start != -1) {
            ranges.add(offsets[start] until offsets[n])
            start = -1
        }
    }
    return ranges
}

/**
 * Positions in `text[0 until size)` of [subsequence] (which must occur in it
 * as a subsequence), packed to the left or to the right, whichever gives
 * fewer runs of consecutive positions; left on a tie.
 */
private fun fewestPieces(subsequence: IntArray, text: IntArray, size: Int): IntArray {
    val left = IntArray(subsequence.size)
    var j = 0
    for (k in subsequence.indices) {
        while (text[j] != subsequence[k]) j++
        left[k] = j++
    }
    val right = IntArray(subsequence.size)
    j = size - 1
    for (k in subsequence.indices.reversed()) {
        while (text[j] != subsequence[k]) j--
        right[k] = j--
    }
    fun pieces(p: IntArray): Int {
        var n = 0
        for (k in p.indices) if (k == 0 || p[k] != p[k - 1] + 1) n++
        return n
    }
    return if (pieces(right) < pieces(left)) right else left
}

/**
 * A normalized copy of a string that remembers, for every code point it
 * holds, which code point of the original produced it.
 */
internal class OriginMap private constructor(
    val codePoints: IntArray,
    /** `origin[k]`: index in the original of the code point behind `codePoints[k]`. */
    val origin: IntArray,
    val size: Int,
    /** Per original code point: did [stripAccents] delete it outright? */
    val deletedByFold: BooleanArray,
    /** Per original code point: is all it contributes a space, or nothing? */
    val separator: BooleanArray,
) {
    companion object {
        fun of(original: IntArray, folding: Folding): OriginMap {
            var cps = original
            var origin = IntArray(original.size) { it }
            var size = original.size
            val deleted = BooleanArray(original.size)

            if (folding != Folding.DefaultProcess) {
                // stripAccents: one code point becomes zero or more.
                var outCps = IntArray(size + 8)
                var outOrigin = IntArray(size + 8)
                var n = 0
                for (i in 0 until size) {
                    val folded = foldCodePoints(cps[i])
                    if (folded == null) {
                        if (n == outCps.size) {
                            outCps = outCps.copyOf(n * 2)
                            outOrigin = outOrigin.copyOf(n * 2)
                        }
                        outCps[n] = cps[i]
                        outOrigin[n++] = origin[i]
                    } else {
                        if (folded.isEmpty()) deleted[origin[i]] = true
                        for (cp in folded) {
                            if (n == outCps.size) {
                                outCps = outCps.copyOf(n * 2)
                                outOrigin = outOrigin.copyOf(n * 2)
                            }
                            outCps[n] = cp
                            outOrigin[n++] = origin[i]
                        }
                    }
                }
                cps = outCps
                origin = outOrigin
                size = n
            }

            if (folding != Folding.StripAccents) {
                // defaultProcess: one-to-one, then trimmed at both ends.
                val outCps = IntArray(size)
                for (i in 0 until size) {
                    outCps[i] = if (isWordCodePoint(cps[i])) lowerCodePoint(cps[i]) else 0x20
                }
                var start = 0
                var end = size
                while (start < end && outCps[start] == 0x20) start++
                while (end > start && outCps[end - 1] == 0x20) end--
                cps = outCps.copyOfRange(start, end)
                origin = origin.copyOfRange(start, end)
                size = end - start
            }

            if (folding == Folding.SearchFoldCompact) {
                // Runs of spaces keep their first space.
                val outCps = IntArray(size)
                val outOrigin = IntArray(size)
                var n = 0
                for (i in 0 until size) {
                    if (cps[i] == 0x20 && n > 0 && outCps[n - 1] == 0x20) continue
                    outCps[n] = cps[i]
                    outOrigin[n++] = origin[i]
                }
                cps = outCps
                origin = outOrigin
                size = n
            }

            val separator = BooleanArray(original.size) { true }
            for (i in 0 until size) if (cps[i] != 0x20) separator[origin[i]] = false
            return OriginMap(cps, origin, size, deleted, separator)
        }
    }
}

// ---------------------------------------------------------------------------

internal fun charOffsets(cps: IntArray): IntArray {
    val off = IntArray(cps.size + 1)
    for (i in cps.indices) off[i + 1] = off[i] + if (cps[i] < 0x10000) 1 else 2
    return off
}

/** Appends matched (i, j) pairs of one LCS path, flattened, in order. */
private fun hirschberg(
    a: IntArray, aFrom: Int, aTo: Int,
    b: IntArray, bFrom: Int, bTo: Int,
    out: MutableList<Int>,
) {
    val m = aTo - aFrom
    if (m == 0 || bTo <= bFrom) return
    if (m == 1) {
        val c = a[aFrom]
        for (j in bFrom until bTo) {
            if (b[j] == c) {
                out.add(aFrom)
                out.add(j)
                return
            }
        }
        return
    }
    val mid = (aFrom + aTo) / 2
    val n = bTo - bFrom
    val f = IntArray(n + 1)
    val g = IntArray(n + 1)
    lcsRowForward(a, aFrom, mid, b, bFrom, bTo, f)
    lcsRowBackward(a, mid, aTo, b, bFrom, bTo, g)
    var split = 0
    var best = -1
    for (j in 0..n) {
        val v = f[j] + g[n - j]
        if (v > best) {
            best = v
            split = j
        }
    }
    hirschberg(a, aFrom, mid, b, bFrom, bFrom + split, out)
    hirschberg(a, mid, aTo, b, bFrom + split, bTo, out)
}

/** row[j] = LCS(a[aFrom until aTo), b[bFrom until bFrom + j)). */
private fun lcsRowForward(
    a: IntArray, aFrom: Int, aTo: Int,
    b: IntArray, bFrom: Int, bTo: Int,
    row: IntArray,
) {
    val n = bTo - bFrom
    row.fill(0, 0, n + 1)
    for (i in aFrom until aTo) {
        val ca = a[i]
        var prevDiag = 0
        for (j in 1..n) {
            val tmp = row[j]
            row[j] = if (ca == b[bFrom + j - 1]) prevDiag + 1 else maxOf(row[j], row[j - 1])
            prevDiag = tmp
        }
    }
}

/** row[j] = LCS(a[aFrom until aTo), b[bTo - j until bTo)). */
private fun lcsRowBackward(
    a: IntArray, aFrom: Int, aTo: Int,
    b: IntArray, bFrom: Int, bTo: Int,
    row: IntArray,
) {
    val n = bTo - bFrom
    row.fill(0, 0, n + 1)
    for (i in aTo - 1 downTo aFrom) {
        val ca = a[i]
        var prevDiag = 0
        for (j in 1..n) {
            val tmp = row[j]
            row[j] = if (ca == b[bTo - j]) prevDiag + 1 else maxOf(row[j], row[j - 1])
            prevDiag = tmp
        }
    }
}
