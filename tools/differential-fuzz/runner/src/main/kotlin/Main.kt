import io.github.likhithsj.kmatch.*
import java.io.File

fun unhex(h: String): String {
    if (h == "-") return ""
    val sb = StringBuilder(h.length / 4)
    var i = 0
    while (i < h.length) { sb.append(h.substring(i, i + 4).toInt(16).toChar()); i += 4 }
    return sb.toString()
}
fun hex(s: String): String = if (s.isEmpty()) "-" else buildString { for (c in s) append("%04x".format(c.code)) }
fun bits(d: Double): String = "%016x".format(java.lang.Double.doubleToRawLongBits(d))
fun cut(s: String): Double? = if (s == "-") null else java.lang.Double.longBitsToDouble(java.lang.Long.parseUnsignedLong(s, 16))

val fuzzFns: Map<String, (String, String, ((String) -> String)?, Double?) -> Double> = mapOf(
    "ratio" to Fuzz::ratio, "partial_ratio" to Fuzz::partialRatio,
    "token_sort_ratio" to Fuzz::tokenSortRatio, "token_set_ratio" to Fuzz::tokenSetRatio,
    "token_ratio" to Fuzz::tokenRatio, "partial_token_sort_ratio" to Fuzz::partialTokenSortRatio,
    "partial_token_set_ratio" to Fuzz::partialTokenSetRatio, "partial_token_ratio" to Fuzz::partialTokenRatio,
    "WRatio" to Fuzz::weightedRatio, "QRatio" to Fuzz::quickRatio,
)
val scorers: Map<String, Scorer> = mapOf(
    "ratio" to Scorers.Ratio, "partial_ratio" to Scorers.PartialRatio,
    "token_sort_ratio" to Scorers.TokenSortRatio, "token_set_ratio" to Scorers.TokenSetRatio,
    "token_ratio" to Scorers.TokenRatio, "partial_token_sort_ratio" to Scorers.PartialTokenSortRatio,
    "partial_token_set_ratio" to Scorers.PartialTokenSetRatio, "partial_token_ratio" to Scorers.PartialTokenRatio,
    "WRatio" to Scorers.WeightedRatio, "QRatio" to Scorers.QuickRatio,
)

fun cpCount(s: String) = s.codePointCount(0, s.length)

fun main(args: Array<String>) {
    val out = File(args[1]).bufferedWriter()
    File(args[0]).useLines { lines ->
        for (line in lines) {
            val p = line.split('\t')
            val id = p[0]
            val res: String = try {
                when (p[1]) {
                    "s" -> { // id s scorer s1 s2 proc cutoff
                        val proc: ((String) -> String)? = if (p[5] == "1") ::defaultProcess else null
                        bits(fuzzFns.getValue(p[2])(unhex(p[3]), unhex(p[4]), proc, cut(p[6])))
                    }
                    "dp" -> hex(defaultProcess(unhex(p[2])))
                    "sa" -> hex(stripAccents(unhex(p[2])))
                    "mb" -> {
                        val a = unhex(p[2]); val b = unhex(p[3])
                        val blocks = matchingBlocks(a, b)
                        var ok = true; var n = 0; var pa = -1; var pb = -1
                        for (blk in blocks) {
                            if (blk.length <= 0 || blk.aStart < 0 || blk.bStart < 0 || blk.aStart + blk.length > a.length || blk.bStart + blk.length > b.length) { ok = false; break }
                            val sa = a.substring(blk.aStart, blk.aStart + blk.length)
                            if (sa != b.substring(blk.bStart, blk.bStart + blk.length)) ok = false
                            if (blk.aStart < pa || blk.bStart < pb) ok = false          // ascending, non-overlapping
                            if (blk.aStart == pa && blk.bStart == pb) ok = false        // maximal (not mergeable)
                            pa = blk.aStart + blk.length; pb = blk.bStart + blk.length
                            n += cpCount(sa)
                        }
                        val r = matchingRanges(a, b)
                        if (r.size != blocks.size || r.zip(blocks).any { (x, y) -> x.first != y.bStart || x.last + 1 != y.bStart + y.length }) ok = false
                        "$n;${if (ok) 1 else 0}"
                    }
                    "x1", "xt", "xa" -> { // id op scorer query choices proc cutoff limit
                        val proc: ((String) -> String)? = if (p[5] == "1") ::defaultProcess else null
                        val choices = if (p[4] == "") emptyList() else p[4].split(',').map(::unhex)
                        val sc = scorers.getValue(p[2]); val q = unhex(p[3]); val c = cut(p[6])
                        when (p[1]) {
                            "x1" -> extractOne(q, choices, sc, proc, c)?.let { "${it.index}:${bits(it.score)}" } ?: "none"
                            "xt" -> extractTop(q, choices, p[7].toInt(), sc, proc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                            else -> extractAll(q, choices, sc, proc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                        }
                    }
                    "sf" -> hex(searchFold(unhex(p[2])))
                    "xk", "xk1" -> { // id op scorer query items(f1|f2,f1|f2...) proc cutoff : multi-field
                        val proc: ((String) -> String)? = if (p[5] == "1") ::defaultProcess else null
                        val items: List<List<String>> = if (p[4] == "") emptyList() else p[4].split(',').map { it.split('|').map(::unhex) }
                        val sels = listOf<(List<String>) -> String>({ it[0] }, { it[1] })
                        val sc = scorers.getValue(p[2]); val q = unhex(p[3]); val c = cut(p[6])
                        if (p[1] == "xk") extractAll(q, items, sels, sc, proc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                        else extractOne(q, items, sels, sc, proc, c)?.let { "${it.index}:${bits(it.score)}" } ?: "none"
                    }
                    "xc" -> { // custom-scorer (string) path must equal the prepared path
                        val proc: ((String) -> String)? = if (p[5] == "1") ::defaultProcess else null
                        val choices = if (p[4] == "") emptyList() else p[4].split(',').map(::unhex)
                        val f = fuzzFns.getValue(p[2]); val q = unhex(p[3]); val c = cut(p[6])
                        val custom = Scorer { a, b, cc -> f(a, b, null, cc) }
                        extractAll(q, choices, custom, proc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                    }
                    "dd" -> { // id dd scorer items proc thresholdBits
                        val proc: ((String) -> String)? = if (p[4] == "1") ::defaultProcess else null
                        val items = if (p[3] == "") emptyList() else p[3].split(',').map(::unhex)
                        dedupe(items, cut(p[5])!!, scorers.getValue(p[2]), proc).joinToString(",") { hex(it) }
                    }
                    "sfc" -> hex(searchFoldCompact(unhex(p[2])))
                    "pa" -> { // id pa s1 s2 proc cutoff : partialRatioAlignment
                        val proc: ((String) -> String)? = if (p[4] == "1") ::defaultProcess else null
                        Fuzz.partialRatioAlignment(unhex(p[2]), unhex(p[3]), proc, cut(p[5]))
                            ?.let { "${bits(it.score)};${it.srcStart};${it.srcEnd};${it.destStart};${it.destEnd}" } ?: "none"
                    }
                    "pxa", "px1", "pxt" -> { // prepared single-key choices == process.extract
                        val proc: ((String) -> String)? = if (p[5] == "1") ::defaultProcess else null
                        val choices = if (p[4] == "") emptyList() else p[4].split(',').map(::unhex)
                        val prepared = prepareChoices(choices, proc)
                        val sc = scorers.getValue(p[2]); val q = unhex(p[3]); val c = cut(p[6])
                        when (p[1]) {
                            "px1" -> prepared.extractOne(q, sc, c)?.let { "${it.index}:${bits(it.score)}" } ?: "none"
                            "pxt" -> prepared.extractTop(q, p[7].toInt(), sc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                            else -> prepared.extractAll(q, sc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                        }
                    }
                    "wf" -> { // id wf scorer1 scorer2 weight2bits query items(f1|f2,...) proc cutoff : weighted fields
                        val proc: ((String) -> String)? = if (p[7] == "1") ::defaultProcess else null
                        val items: List<List<String>> = if (p[6] == "") emptyList() else p[6].split(',').map { it.split('|').map(::unhex) }
                        val fields = listOf(
                            Field<List<String>>({ it[0] }, scorer = scorers.getValue(p[2])),
                            Field<List<String>>({ it[1] }, weight = cut(p[4])!!, scorer = scorers.getValue(p[3])),
                        )
                        prepareChoices(items, fields, proc).extractAll(unhex(p[5]), scoreCutoff = cut(p[8]))
                            .joinToString(",") { "${it.index}:${it.field}:${bits(it.score)}:${bits(it.rawScore)}" }
                    }
                    "inc" -> { // id inc scorer s1 s2 proc cutoff : Scorer.inclusive()
                        val a = if (p[5] == "1") defaultProcess(unhex(p[3])) else unhex(p[3])
                        val b = if (p[5] == "1") defaultProcess(unhex(p[4])) else unhex(p[4])
                        bits(scorers.getValue(p[2]).inclusive().score(a, b, cut(p[6])))
                    }
                    "xi" -> { // extraction with an inclusive preset (prepared path) and an inclusive lambda (string path)
                        val proc: ((String) -> String)? = if (p[5] == "1") ::defaultProcess else null
                        val choices = if (p[4] == "") emptyList() else p[4].split(',').map(::unhex)
                        val f = fuzzFns.getValue(p[2]); val q = unhex(p[3]); val c = cut(p[6])
                        val preset = extractAll(q, choices, scorers.getValue(p[2]).inclusive(), proc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                        val lambda = extractAll(q, choices, Scorer { a, b, cc -> f(a, b, null, cc) }.inclusive(), proc, c).joinToString(",") { "${it.index}:${bits(it.score)}" }
                        if (preset == lambda) preset else "PRESET[$preset] != LAMBDA[$lambda]"
                    }
                    "tp" -> { // id tp query choice cutoff : tokenPrefixRatio on processed text
                        @OptIn(ExperimentalKmatchApi::class)
                        bits(Fuzz.tokenPrefixRatio(unhex(p[2]), unhex(p[3]), ::defaultProcess, cut(p[4])))
                    }
                    "mr" -> { // id mr query choice : fold-aware ranges are well-formed for every Folding
                        val q = unhex(p[2]); val c = unhex(p[3])
                        var ok = true
                        for (folding in Folding.entries) {
                            var previousEnd = -1
                            for (r in matchingRanges(q, c, folding)) {
                                if (r.first <= previousEnd || r.last < r.first || r.last >= c.length) ok = false
                                // never split a surrogate pair
                                if (r.first > 0 && c[r.first].isLowSurrogate() && c[r.first - 1].isHighSurrogate()) ok = false
                                if (r.last + 1 < c.length && c[r.last].isHighSurrogate() && c[r.last + 1].isLowSurrogate()) ok = false
                                previousEnd = r.last
                            }
                        }
                        // A choice matched against itself is one range that runs to its end. It starts at
                        // the first character the fold keeps: accents ahead of it have no letter to attach to.
                        val self = matchingRanges(c, c, Folding.StripAccents)
                        if (stripAccents(c).isNotEmpty()) {
                            val start = c.indices.first { stripAccents(c.substring(0, it + 1)).isNotEmpty() }
                            if (self.size != 1 || self[0] != (start until c.length)) ok = false
                        }
                        if (ok) "ok" else "bad"
                    }
                    else -> "?"
                }
            } catch (e: Throwable) { "EXC:" + e::class.simpleName + ":" + (e.message ?: "").take(80).replace('\t', ' ').replace('\n', ' ') }
            out.write(id); out.write("\t"); out.write(res); out.write("\n")
        }
    }
    out.close()
}
