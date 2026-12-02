package io.github.likhithsj.kmatch

/**
 * Folds accents and compatibility forms for diacritic-insensitive search:
 * `"São"` → `"Sao"`, `"Łódź"` → `"Lodz"`, `"ﬁ"` → `"fi"`,
 * full-width `"Ｔｏｋｙｏ"` → `"Tokyo"`, `"jalapeño"` → `"jalapeno"`.
 *
 * The fold is NFKD decomposition, dropping marks only from scripts where
 * marks are optional vocalization (Latin/Greek/Cyrillic combining accents,
 * Hebrew points and cantillation, Arabic harakat), plus an explicit fold of
 * the Latin letters that don't decompose (`ø`→`o`, `æ`→`ae`, `ß`→`ss`,
 * `ẞ`→`SS`, `ł`→`l`, `þ`→`th`, …). Case is preserved.
 *
 * Characters whose marks carry meaning are left exactly as they are: Indic
 * and Southeast Asian vowel signs, Japanese voiced kana (`が` stays `が`),
 * Thai and Lao `ำ`, and Hangul, which stays composed. Punctuation is never
 * deleted, only marks: the Hebrew maqaf (`־`) is kept so the words it joins
 * stay separate.
 *
 * This is kmatch's own opt-in processor, NOT part of RapidFuzz parity:
 * RapidFuzz never folds, and no built-in scorer calls this unless you pass
 * it as the `processor`. For search you usually want [searchFold], which
 * also applies [defaultProcess].
 */
public fun stripAccents(s: String): String {
    val cps = s.toCodePoints()
    var changed = false
    for (cp in cps) {
        if (foldIndex(cp) >= 0) {
            changed = true
            break
        }
    }
    if (!changed) return s
    return buildString(s.length) {
        for (cp in cps) {
            val i = foldIndex(cp)
            if (i >= 0) {
                append(FOLD_DATA, FOLD_OFFSETS[i], FOLD_OFFSETS[i + 1])
            } else if (cp < 0x10000) {
                append(cp.toChar())
            } else {
                val c = cp - 0x10000
                append(((c shr 10) + 0xD800).toChar())
                append(((c and 0x3FF) + 0xDC00).toChar())
            }
        }
    }
}

/**
 * The processor for accent-insensitive search: [stripAccents] followed by
 * [defaultProcess] (lowercase, de-punctuate, trim). With it, `"caffe latte"`
 * matches `"Caffè Latte"` at 100 and `"jalapeno"` matches `"Jalapeño"`.
 *
 * ```kotlin
 * extractTop(query, items, keySelector = { it.name }, processor = ::searchFold)
 * ```
 */
public fun searchFold(s: String): String = defaultProcess(stripAccents(s))

/**
 * [searchFold] with runs of spaces collapsed to one: the processor to prefer
 * for search boxes.
 *
 * [defaultProcess] turns every punctuation character into a space of its own,
 * so `"Bacon, Gouda & Egg"` becomes `"bacon  gouda   egg"`. Token scorers do
 * not mind, but [Fuzz.ratio], [Fuzz.partialRatio] and the first step of
 * [Fuzz.weightedRatio] count those extra spaces as differences from what a
 * user types (`"bacon gouda egg"`). Collapsing them removes that penalty.
 *
 * This is a separate, opt-in processor: [searchFold] keeps those spaces, so
 * code that uses it is not affected by this one existing. Like [searchFold]
 * it is kmatch's own and not part of RapidFuzz parity.
 */
public fun searchFoldCompact(s: String): String = collapseSpaces(searchFold(s))

/** Collapses runs of U+0020 to a single space and trims both ends. */
internal fun collapseSpaces(s: String): String {
    if (!s.contains("  ") && !s.startsWith(' ') && !s.endsWith(' ')) return s
    return buildString(s.length) {
        var pendingSpace = false
        for (c in s) {
            if (c == ' ') {
                pendingSpace = isNotEmpty()
            } else {
                if (pendingSpace) append(' ')
                pendingSpace = false
                append(c)
            }
        }
    }
}

/** The fold of [cp] as code points, or null when [cp] folds to itself. */
internal fun foldCodePoints(cp: Int): IntArray? {
    val i = foldIndex(cp)
    if (i < 0) return null
    return FOLD_DATA.substring(FOLD_OFFSETS[i], FOLD_OFFSETS[i + 1]).toCodePoints()
}

/** Index into the fold tables, or -1 when [cp] folds to itself. */
private fun foldIndex(cp: Int): Int {
    var lo = 0
    var hi = FOLD_KEYS.size - 1
    while (lo <= hi) {
        val mid = (lo + hi) ushr 1
        when {
            cp < FOLD_KEYS[mid] -> hi = mid - 1
            cp > FOLD_KEYS[mid] -> lo = mid + 1
            else -> return mid
        }
    }
    return -1
}
