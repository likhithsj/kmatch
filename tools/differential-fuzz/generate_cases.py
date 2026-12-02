#!/usr/bin/env python3
"""Generates differential-fuzz cases and the reference answers for them.

Random string pairs (dense small alphabets, shuffled/mutated token lists with
every separator the tokenizer knows, strings crossing the 64- and 128-code-
point block boundaries, very long strings, needles cut out of haystacks,
equal-length pairs, mixed-script soup) are scored by every scorer, with and
without default_process, at several cutoffs each -- always including the
pair's own exact score and the doubles one ulp either side of it.

Checked against RapidFuzz itself, bit for bit:
  scorers, partial_ratio_alignment, default_process over every code point,
  extractOne / extract (plain, through a custom scorer, through prepared
  choices).
Checked against a reference written here from the documented definition:
  multi-field extraction, weighted fields, inclusive cutoffs, dedupe,
  tokenPrefixRatio, stripAccents / searchFold / searchFoldCompact over every
  code point (the fold needs Python 3.12, whose Unicode 15.0.0 the fold table
  is pinned to; on any other Python those cases are skipped with a notice).
Checked as properties (no oracle): matchingBlocks and fold-aware ranges.

Usage: python3 generate_cases.py <pairs> <seed> <out-dir>
Writes <out-dir>/cases.tsv and <out-dir>/expected.tsv (strings as UTF-16BE
hex, doubles as raw IEEE-754 bits, so comparison is exact).
"""
import importlib.util
import math
import pathlib
import random
import struct
import sys
import unicodedata

import rapidfuzz
from rapidfuzz import fuzz, process, utils
from rapidfuzz.distance import LCSseq

PIN = "3.14.5"
if rapidfuzz.__version__ != PIN:
    sys.exit(f"rapidfuzz {rapidfuzz.__version__} installed but {PIN} required; run: pip install rapidfuzz=={PIN}")
# The parity target is the C++ backend; the pure-Python fallback differs
# (tokenizer whitespace, cutoff gating) and must not be used as the oracle.
if not fuzz.ratio.__module__.startswith("rapidfuzz.fuzz_cpp"):
    sys.exit(f"RapidFuzz is running its {fuzz.ratio.__module__} backend; the C++ backend is required")
if len(sys.argv) != 4:
    sys.exit(__doc__)

N = int(sys.argv[1])
rnd = random.Random(int(sys.argv[2]))
OUT_DIR = sys.argv[3]
SC = {n: getattr(fuzz, n) for n in ["ratio","partial_ratio","token_sort_ratio","token_set_ratio","token_ratio",
      "partial_token_sort_ratio","partial_token_set_ratio","partial_token_ratio","WRatio","QRatio"]}

def hx(s): return "-" if s == "" else s.encode("utf-16-be").hex()
def bits(x): return struct.pack(">d", float(x)).hex()

# All 29 separators (27 always; U+0085 and U+00A0 only in wide strings), the
# plain space weighted up, plus look-alikes that are NOT separators (ZWSP,
# BOM, Mongolian vowel separator). Written as escapes on purpose: most of
# these are invisible in an editor.
WS = [" ", " ", " ", " ", "  ", "\t", "\n", "\r", "\x0b", "\x0c", "\x1c", "\x1d", "\x1e", "\x1f", "\x85", "\xa0", " ",
      " ", " ", " ", " ", " ", " ", " ", " ", " ", " ", " ",
      " ", " ", " ", " ", "　", "​", "﻿", "᠎"]
VOCAB = ["new","york","jets","giants","the","a","of","Caffè","latte","LATTE","mocha","straße","Ünïcödé","naïve","日本","東京",
         "😀","👍🏽","x","xy","abc","abd","café","cafe","123","42","foo_bar","hello","world","hello!","İstanbul","ǅ","ß","²","Ⅷ","ﬁn"]
POOLS = ["ab", "abc", "abcdefgh", "abcdefghijklmnopqrstuvwxyz", "aàáâãäå", "αβγδε", "абвгд", "日本語東京", "😀😁😂🤣😃",
         "a_b-c.d,e;f!", "aA bB", "́̈e", "0123456789"]

def rstr(pool, lo, hi):
    return "".join(rnd.choice(pool) for _ in range(rnd.randint(lo, hi)))
def mutate(s, k):
    s = list(s)
    for _ in range(k):
        op = rnd.random(); pool = rnd.choice(POOLS)
        if op < 0.3 and s: del s[rnd.randrange(len(s))]
        elif op < 0.6: s.insert(rnd.randint(0, len(s)), rnd.choice(pool))
        elif op < 0.85 and s: s[rnd.randrange(len(s))] = rnd.choice(pool)
        elif len(s) > 1:
            i = rnd.randrange(len(s) - 1); s[i], s[i+1] = s[i+1], s[i]
    return "".join(s)
def words():
    n = rnd.randint(0, 7)
    toks = [rnd.choice(VOCAB) for _ in range(n)]
    s = rnd.choice(["", "", " ", "\t"]) + "".join(t + rnd.choice(WS) for t in toks)
    return s if rnd.random() < 0.5 else s.rstrip()
def pair():
    k = rnd.random()
    if k < 0.15:
        p = rnd.choice(POOLS[:3]); return rstr(p, 0, 12), rstr(p, 0, 12)
    if k < 0.40:
        a = words(); b = words() if rnd.random() < 0.4 else None
        if b is None:
            toks = a.split(); rnd.shuffle(toks)
            if toks and rnd.random() < 0.5: toks = toks[: rnd.randint(1, len(toks))]
            if rnd.random() < 0.5: toks += [rnd.choice(VOCAB)]
            b = rnd.choice(WS).join(toks)
            if rnd.random() < 0.3: b = mutate(b, rnd.randint(1, 3))
        return a, b
    if k < 0.60:  # long, crossing 64/128 boundaries
        p = rnd.choice(POOLS[:8]); a = rstr(p, 55, 210)
        b = mutate(a, rnd.randint(0, 25)) if rnd.random() < 0.6 else rstr(p, 1, 210)
        return (a, b) if rnd.random() < 0.5 else (b, a)
    if k < 0.72:  # needle in haystack (partial ratio)
        p = rnd.choice(POOLS); h = rstr(p, 5, 150)
        i = rnd.randrange(len(h)); j = min(len(h), i + rnd.randint(1, 70))
        n = mutate(h[i:j], rnd.randint(0, 3))
        return (n, h) if rnd.random() < 0.5 else (h, n)
    if k < 0.82:  # equal length
        p = rnd.choice(POOLS); L = rnd.choice([1,2,3,5,8,13,63,64,65,127,128,129])
        a = rstr(p, L, L); b = "".join(rnd.choice(p) if rnd.random() < 0.3 else c for c in a)
        return a, b
    if k < 0.92:  # unicode soup
        p = "".join(POOLS) + "".join(WS)
        return rstr(p, 0, 40), rstr(p, 0, 40)
    if k < 0.94:  # very long (many machine words)
        p = rnd.choice(POOLS[:4]); a = rstr(p, 300, 1600)
        b = mutate(a, rnd.randint(0, 60)) if rnd.random() < 0.5 else rstr(p, 200, 2200)
        if rnd.random() < 0.4: b = a[rnd.randrange(len(a)//2): ][: rnd.randint(80, 900)]
        return (a, b) if rnd.random() < 0.5 else (b, a)
    return rnd.choice([("", ""), ("", "a"), ("a", ""), (" ", " "), ("a", "a"), ("  \t", "x"), ("_", "-"), ("ab", "ba"),
                       ("a b", "b a"), ("a a", "a"), ("\xa0a\xa0", "a"), ("A", "a"), ("İ", "i̇"), ("ǅ", "ǆ")])

cases = open(OUT_DIR + "/cases.tsv", "w", encoding="ascii")
exp = open(OUT_DIR + "/expected.tsv", "w", encoding="ascii")
cid = 0
def emit(fields, expected):
    global cid
    cid += 1
    cases.write(str(cid) + "\t" + "\t".join(fields) + "\n"); exp.write(str(cid) + "\t" + expected + "\n")

def cutoffs(base):
    """No cutoff, the pair's own exact score, one ulp either side of it, and
    two more drawn from fixed, random and extreme values."""
    extras = [rnd.uniform(0, 100), 100.0, 0.0, float(round(base)), 100.5, rnd.choice([50.0, 70.0, 80.0, 90.0]),
              -1.0, 1e-9, 0.001, 99.99999999999999, 100.00000000000001, base * 0.95 / 0.95, base / 0.9 * 0.9]
    return [None, base, math.nextafter(base, math.inf), math.nextafter(base, -math.inf)] + rnd.sample(extras, 2)

pairs = [pair() for _ in range(N)]
for a, b in pairs:
    for name, fn in SC.items():
        for proc in (0, 1):
            P = utils.default_process if proc else None
            base = fn(a, b, processor=P)
            for c in cutoffs(base):
                e = fn(a, b, processor=P, score_cutoff=c)
                emit(["s", name, hx(a), hx(b), str(proc), "-" if c is None else bits(c)], bits(e))
    emit(["mb", hx(a), hx(b)], f"{int(LCSseq.similarity(a, b))};1")

# default_process over every code point (surrogates excluded), in context
for start in range(0, 0x110000, 2048):
    cps = [c for c in range(start, min(start + 2048, 0x110000)) if not (0xD800 <= c <= 0xDFFF)]
    if not cps: continue
    s = "q" + "q".join(chr(c) for c in cps) + "q"
    emit(["dp", hx(s)], hx(utils.default_process(s)))
for a, b in pairs[:1500]:
    emit(["dp", hx(a)], hx(utils.default_process(a)))

# extraction
names = list(SC)
for _ in range(max(200, N // 3)):
    name = rnd.choice(names); fn = SC[name]
    base = [pair() for _ in range(rnd.randint(0, 25))]
    choices = [x for pr in base for x in pr][: rnd.randint(0, 40)]
    if choices and rnd.random() < 0.5: choices += rnd.sample(choices, min(3, len(choices)))  # duplicates -> ties
    q = rnd.choice(choices) if choices and rnd.random() < 0.5 else pair()[0]
    if rnd.random() < 0.5: q = mutate(q, 2)
    proc = rnd.randint(0, 1); P = utils.default_process if proc else None
    for c in [None, rnd.uniform(0, 100), rnd.choice([0.0, 50.0, 85.5, 90.0, 100.0])]:
        cb = "-" if c is None else bits(c)
        ch = ",".join(hx(x) for x in choices)
        r = process.extractOne(q, choices, scorer=fn, processor=P, score_cutoff=c)
        emit(["x1", name, hx(q), ch, str(proc), cb, "0"], "none" if r is None else f"{r[2]}:{bits(r[1])}")
        lim = rnd.choice([1, 2, 5, 100])
        r = process.extract(q, choices, scorer=fn, processor=P, score_cutoff=c, limit=lim)
        emit(["xt", name, hx(q), ch, str(proc), cb, str(lim)], ",".join(f"{x[2]}:{bits(x[1])}" for x in r))
        r = process.extract(q, choices, scorer=fn, processor=P, score_cutoff=c, limit=None)
        r = sorted(r, key=lambda x: x[2])
        emit(["xa", name, hx(q), ch, str(proc), cb, "0"], ",".join(f"{x[2]}:{bits(x[1])}" for x in r))
# ---- multi-field extraction (keySelectors): best field wins
for _ in range(max(150, N // 4)):
    name = rnd.choice(names); fn = SC[name]
    items = [pair() for _ in range(rnd.randint(0, 18))]
    q = (rnd.choice(items)[rnd.randint(0, 1)] if items and rnd.random() < 0.6 else pair()[0])
    if rnd.random() < 0.5: q = mutate(q, 2)
    proc = rnd.randint(0, 1); P = utils.default_process if proc else None
    for c in [None, rnd.uniform(0, 100), rnd.choice([0.0, 60.0, 90.0, 100.0])]:
        cb = "-" if c is None else bits(c)
        enc = ",".join(hx(a) + "|" + hx(b) for a, b in items)
        bests = [max(fn(q, a, processor=P, score_cutoff=c), fn(q, b, processor=P, score_cutoff=c)) for a, b in items]
        lo = 0.0 if c is None else c
        emit(["xk", name, hx(q), enc, str(proc), cb], ",".join(f"{i}:{bits(v)}" for i, v in enumerate(bests) if v >= lo))
        ok = [(i, v) for i, v in enumerate(bests) if v >= lo]
        if ok:
            m = max(v for _, v in ok); i = next(i for i, v in ok if v == m)
            emit(["xk1", name, hx(q), enc, str(proc), cb], f"{i}:{bits(m)}")
        else:
            emit(["xk1", name, hx(q), enc, str(proc), cb], "none")

# ---- custom Scorer path: same answers as rapidfuzz.process.extract
for _ in range(max(150, N // 4)):
    name = rnd.choice(names); fn = SC[name]
    choices = [x for pr in [pair() for _ in range(rnd.randint(0, 20))] for x in pr]
    q = rnd.choice(choices) if choices and rnd.random() < 0.5 else pair()[0]
    proc = rnd.randint(0, 1); P = utils.default_process if proc else None
    for c in [None, rnd.uniform(0, 100)]:
        r = sorted(process.extract(q, choices, scorer=fn, processor=P, score_cutoff=c, limit=None), key=lambda x: x[2])
        emit(["xc", name, hx(q), ",".join(hx(x) for x in choices), str(proc), "-" if c is None else bits(c)],
             ",".join(f"{x[2]}:{bits(x[1])}" for x in r))

# ---- dedupe against its documented rules (longest key in code points, then
# smallest in code-point order, then earliest; output in order of first election)
def dedupe_spec(items, threshold, fn, P):
    keys = [P(x) if P else x for x in items]
    if len(items) < 2: return list(items)
    out, chosen = [], set()
    for i in range(len(items)):
        rep = -1
        for j in range(len(items)):
            if fn(keys[i], keys[j], score_cutoff=threshold) >= threshold:
                if rep == -1 or len(items[j]) > len(items[rep]) or (len(items[j]) == len(items[rep]) and items[j] < items[rep]):
                    rep = j
        if rep == -1: rep = i
        if rep not in chosen: chosen.add(rep); out.append(items[rep])
    return out
for _ in range(max(150, N // 4)):
    name = rnd.choice(["token_set_ratio", "ratio", "WRatio", "QRatio", "partial_ratio", "token_sort_ratio"]); fn = SC[name]
    base = [pair()[0] for _ in range(rnd.randint(0, 9))]
    items = base + [mutate(x, rnd.randint(0, 2)) for x in base if rnd.random() < 0.6] + [x for x in base if rnd.random() < 0.2]
    rnd.shuffle(items)
    items = [x for x in items if "," not in x]
    proc = rnd.randint(0, 1); P = utils.default_process if proc else None
    th = rnd.choice([70.0, 50.0, 90.0, 100.0, 0.0, rnd.uniform(40, 100)])
    emit(["dd", name, ",".join(hx(x) for x in items), str(proc), bits(th)], ",".join(hx(x) for x in dedupe_spec(items, th, fn, P)))
# ---- partial_ratio_alignment (positions converted to UTF-16 units, as kmatch reports them)
def u16(s, i): return len(s[:i].encode("utf-16-le")) // 2
for a, b in pairs:
    for proc in (0, 1):
        P = utils.default_process if proc else None
        pa, pb = (P(a), P(b)) if proc else (a, b)
        base = fuzz.partial_ratio(a, b, processor=P)
        for c in [None, base, math.nextafter(base, math.inf), rnd.uniform(0, 100)]:
            r = fuzz.partial_ratio_alignment(a, b, processor=P, score_cutoff=c)
            e = "none" if r is None else f"{bits(r.score)};{u16(pa, r.src_start)};{u16(pa, r.src_end)};{u16(pb, r.dest_start)};{u16(pb, r.dest_end)}"
            emit(["pa", hx(a), hx(b), str(proc), "-" if c is None else bits(c)], e)

# ---- prepared single-key choices: same answers as rapidfuzz.process
for _ in range(max(200, N // 3)):
    name = rnd.choice(names); fn = SC[name]
    choices = [x for pr in [pair() for _ in range(rnd.randint(0, 20))] for x in pr]
    if choices and rnd.random() < 0.5: choices += rnd.sample(choices, min(3, len(choices)))
    q = rnd.choice(choices) if choices and rnd.random() < 0.5 else pair()[0]
    if rnd.random() < 0.5: q = mutate(q, 2)
    proc = rnd.randint(0, 1); P = utils.default_process if proc else None
    for c in [None, rnd.uniform(0, 100), rnd.choice([0.0, 50.0, 85.5, 90.0, 100.0])]:
        cb = "-" if c is None else bits(c); ch = ",".join(hx(x) for x in choices)
        r = process.extractOne(q, choices, scorer=fn, processor=P, score_cutoff=c)
        emit(["px1", name, hx(q), ch, str(proc), cb, "0"], "none" if r is None else f"{r[2]}:{bits(r[1])}")
        lim = rnd.choice([1, 2, 5, 100])
        r = process.extract(q, choices, scorer=fn, processor=P, score_cutoff=c, limit=lim)
        emit(["pxt", name, hx(q), ch, str(proc), cb, str(lim)], ",".join(f"{x[2]}:{bits(x[1])}" for x in r))
        r = sorted(process.extract(q, choices, scorer=fn, processor=P, score_cutoff=c, limit=None), key=lambda x: x[2])
        emit(["pxa", name, hx(q), ch, str(proc), cb, "0"], ",".join(f"{x[2]}:{bits(x[1])}" for x in r))

# ---- weighted fields, from the definition: a field of weight 1 is scored
# with the cutoff as given (RapidFuzz boundary behaviour); a lighter field is
# scored without one, weighted, and kept when the weighted score >= cutoff.
for _ in range(max(200, N // 3)):
    n1, n2 = rnd.choice(names), rnd.choice(names); f1, f2 = SC[n1], SC[n2]
    w2 = rnd.choice([0.85, 0.9, 0.5, 0.95, 1.0, rnd.uniform(0.05, 1.0)])
    items = [pair() for _ in range(rnd.randint(0, 16))]
    items = [(a, b) for a, b in items if "|" not in a + b and "," not in a + b]
    q = (rnd.choice(items)[rnd.randint(0, 1)] if items and rnd.random() < 0.6 else pair()[0])
    if rnd.random() < 0.4: q = mutate(q, 2)
    proc = rnd.randint(0, 1); P = utils.default_process if proc else None
    unbounded = [max(f1(q, a, processor=P), f2(q, b, processor=P) * w2 if w2 != 1.0 else f2(q, b, processor=P)) for a, b in items]
    boundary = rnd.choice(unbounded) if unbounded else 50.0
    for c in [None, rnd.uniform(0, 100), boundary, rnd.choice([0.0, 60.0, 76.5, 85.5])]:
        out = []
        for i, (a, b) in enumerate(items):
            lo = 0.0 if c is None else c
            r1 = f1(q, a, processor=P, score_cutoff=c)
            if w2 == 1.0:
                r2 = f2(q, b, processor=P, score_cutoff=c); s2 = r2
            else:
                r2 = f2(q, b, processor=P); s2 = r2 * w2
            best = None
            if r1 >= lo: best = (0, r1, r1)
            if s2 >= lo and (best is None or s2 > best[1]): best = (1, s2, r2)
            if best is not None: out.append(f"{i}:{best[0]}:{bits(best[1])}:{bits(best[2])}")
        emit(["wf", n1, n2, bits(w2), hx(q), ",".join(hx(a) + "|" + hx(b) for a, b in items), str(proc), "-" if c is None else bits(c)], ",".join(out))

# ---- inclusive cutoffs: the unbounded score, kept iff score >= cutoff as doubles
for a, b in pairs[: max(300, N // 2)]:
    for name, fn in SC.items():
        proc = rnd.randint(0, 1); P = utils.default_process if proc else None
        base = fn(a, b, processor=P)
        for c in [None, base, math.nextafter(base, math.inf), math.nextafter(base, -math.inf), rnd.uniform(0, 100), 0.0, 100.0, 100.5]:
            e = base if (c is None or c <= 0.0 or base >= c) else 0.0
            emit(["inc", name, hx(a), hx(b), str(proc), "-" if c is None else bits(c)], bits(e))
for _ in range(max(150, N // 4)):
    name = rnd.choice(names); fn = SC[name]
    choices = [x for pr in [pair() for _ in range(rnd.randint(1, 15))] for x in pr]
    q = rnd.choice(choices) if rnd.random() < 0.6 else pair()[0]
    proc = rnd.randint(0, 1); P = utils.default_process if proc else None
    scores = [fn(q, x, processor=P) for x in choices]
    for c in [rnd.choice(scores), max(scores), rnd.uniform(0, 100)]:
        emit(["xi", name, hx(q), ",".join(hx(x) for x in choices), str(proc), bits(c)],
             ",".join(f"{i}:{bits(v)}" for i, v in enumerate(scores) if (c <= 0.0 or v >= c)))

# ---- tokenPrefixRatio, from its definition, on default_process-ed text
def token_prefix(q, c):
    qt, ct = [t for t in q.split(" ") if t], [t for t in c.split(" ") if t]
    if not qt or not ct: return 0.0
    weighted, total = 0.0, 0
    for t in qt:
        best = 0.0
        for u in ct:
            v = fuzz.ratio(t, u[: min(len(u), len(t))])
            if v > best:
                best = v
                if v == 100.0: break
        if len(qt) == 1: return best
        weighted += best * len(t); total += len(t)
    return weighted / total
for a, b in pairs[: max(400, N // 2)]:
    pb = utils.default_process(b)
    if rnd.random() < 0.5 and pb.split():
        words = pb.split()
        a = " ".join(w[: rnd.randint(1, len(w))] for w in rnd.sample(words, rnd.randint(1, min(3, len(words)))))
        if rnd.random() < 0.3: a = mutate(a, 1)
    base = token_prefix(utils.default_process(a), pb)
    for c in [None, base, rnd.uniform(0, 100), 100.5]:
        e = base if (c is None or base >= c) else 0.0
        if c is not None and c > 100.0: e = 0.0
        emit(["tp", hx(a), hx(b), "-" if c is None else bits(c)], bits(e))

# ---- fold-aware matching ranges: well-formedness for every Folding
for a, b in pairs[: max(400, N // 2)]:
    if len(a) + len(b) < 400:
        emit(["mr", hx(a), hx(b)], "ok")

# ---- the accent fold over every code point, against the generator's own
# definition. Needs the Unicode version the committed table is pinned to.
sys.dont_write_bytecode = True
gen_path = pathlib.Path(__file__).resolve().parent.parent / "generate_fold_tables.py"
spec = importlib.util.spec_from_file_location("fold_generator", gen_path)
fold_generator = importlib.util.module_from_spec(spec)
spec.loader.exec_module(fold_generator)
if unicodedata.unidata_version != fold_generator.UNIDATA_PIN:
    print(f"NOTE: fold cases skipped (this Python has Unicode {unicodedata.unidata_version}; the fold table is pinned to "
          f"{fold_generator.UNIDATA_PIN}, so run under Python 3.12 to include them)", file=sys.stderr)
else:
    def strip_accents(s):
        return "".join(ch if 0xAC00 <= ord(ch) <= 0xD7A3 else fold_generator.fold(ord(ch)) for ch in s)
    def emit_fold(s):
        sa = strip_accents(s); sf = utils.default_process(sa)
        emit(["sa", hx(s)], hx(sa)); emit(["sf", hx(s)], hx(sf))
        emit(["sfc", hx(s)], hx(" ".join(w for w in sf.split(" ") if w)))
    for start in range(0, 0x110000, 1024):
        cps = [c for c in range(start, min(start + 1024, 0x110000)) if not (0xD800 <= c <= 0xDFFF)]
        if cps: emit_fold("q" + "q".join(chr(c) for c in cps) + "q")
    for c in range(0x110000):  # every foldable code point on its own, too
        if not (0xD800 <= c <= 0xDFFF) and strip_accents(chr(c)) != chr(c): emit_fold(chr(c))
    fold_pool = ("aàáâãäåæçèéñøßẞıłŁđħŧœĲǅﬁﬂ"
                 "Ｔｏ①㎏½²Άάΐאָבּשׁ־׃مَرْ"
                 "क्षिक़ไทยำຳ한글가がぎガパ゙"
                 "\U0001F600ִٰ́̈ -_!,&")
    for _ in range(max(1000, N)): emit_fold("".join(rnd.choice(fold_pool) for _ in range(rnd.randint(0, 30))))
print(cid, "cases")

