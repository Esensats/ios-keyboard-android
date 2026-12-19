#!/usr/bin/env python3
"""
Builds the Kazakh (kk-KZ) language data:

  - packs/dictionaries/kk_words.txt   word<TAB>count, most frequent first
  - packs/dictionaries/kk_ngrams.txt  next-word contexts (1 and 2 words) with probabilities
  - app/src/test/resources/pred/kk.txt  held-out Tatoeba sentences for the benchmark

Sources (all openly licensed):
  1. FrequencyWords (Hermit Dave), content/2018/kk/kk_full.txt
     https://github.com/hermitdave/FrequencyWords
     Word counts from OpenSubtitles 2018. Code MIT; word lists CC BY-SA 4.0.
  2. English Wiktionary's Kazakh dictionary entries via kaikki.org
     https://kaikki.org/dictionary/Kazakh/
     Headwords and inflected forms (Wiktionary text is CC BY-SA 4.0).
     Kazakh is agglutinative, so the inflected forms matter for coverage.
  3. Tatoeba Kazakh sentences (CC BY 2.0 FR, https://tatoeba.org)
     Word usage counts and next-word bigrams/trigrams; 2% of sentences (id % 50 == 0)
     are held out for the tests and left out of the n-grams.

Usage:
    python3 tools/build_kazakh.py [cache dir]

Then update the pack hashes with:
    python3 tools/packs_index.py
"""
import bz2
import collections
import json
import os
import re
import sys
import tempfile
import urllib.request
from pathlib import Path

ROOT = Path(__file__).resolve().parent.parent
PACKS = ROOT / "packs" / "dictionaries"
HELD = ROOT / "app" / "src" / "test" / "resources" / "pred"

URLS = {
    "kk_full.txt": "https://raw.githubusercontent.com/hermitdave/FrequencyWords/master/content/2018/kk/kk_full.txt",
    "kaikki_kk.jsonl": "https://kaikki.org/dictionary/Kazakh/kaikki.org-dictionary-Kazakh.jsonl",
    "kaz_sentences.tsv.bz2": "https://downloads.tatoeba.org/exports/per_language/kaz/kaz_sentences.tsv.bz2",
}

# The 42 letters of the Kazakh Cyrillic alphabet (+ hyphen-less plain words).
KAZAKH_LETTERS = "абвгдеёжзийклмнопрстуфхцчшщъыьэюяәіңғүұқөһ"
WORD_RE = re.compile("^[" + KAZAKH_LETTERS + "]+$")
TOKEN_RE = re.compile(r"[^\W\d_](?:[^\W\d_]|['’\-](?=[^\W\d_]))*", re.UNICODE)
# Common Tatoeba character names are left out of the held-out set so the benchmark
# measures everyday words rather than the Tatoeba cast.
NAMES = {"том", "мэри", "джон", "алиса", "салима", "әлия"}
TRI_MIN, TRI_TOP, MINCOUNT = 6, 8, 2


def fetch(cache, name):
    dest = cache / name
    if not dest.exists():
        print("downloading", URLS[name])
        req = urllib.request.Request(URLS[name], headers={"User-Agent": "ios-keyboard-android build"})
        with urllib.request.urlopen(req, timeout=180) as r, open(dest, "wb") as f:
            f.write(r.read())
    return dest


def read_frequency(cache):
    counts = {}
    for line in fetch(cache, "kk_full.txt").read_text(encoding="utf-8").splitlines():
        p = line.split()
        if len(p) == 2 and p[1].isdigit():
            w = p[0].lower()
            if WORD_RE.match(w) and w not in counts:
                counts[w] = int(p[1])
    return counts


def read_wiktionary(cache):
    """Cyrillic headwords and inflected forms from Wiktionary's Kazakh entries."""
    heads, forms = set(), set()
    with open(fetch(cache, "kaikki_kk.jsonl"), encoding="utf-8") as f:
        for line in f:
            try:
                d = json.loads(line)
            except ValueError:
                continue
            if d.get("lang_code") != "kk":
                continue
            w = (d.get("word") or "").lower()
            if WORD_RE.match(w):
                heads.add(w)
            for form in d.get("forms") or []:
                t = (form.get("form") or "").lower()
                if WORD_RE.match(t):
                    forms.add(t)
    return heads, forms


def read_tatoeba(cache):
    """Returns (train sentences as token lists, held-out sentences, token counts)."""
    train, held = [], []
    counts = collections.Counter()
    path = fetch(cache, "kaz_sentences.tsv.bz2")
    with bz2.open(path, "rt", encoding="utf-8") as f:
        for line in f:
            parts = line.rstrip("\n").split("\t")
            if len(parts) < 3 or not parts[0].isdigit():
                continue
            raw = parts[2]
            toks = [t.lower().replace("’", "'") for t in TOKEN_RE.findall(raw)]
            if not toks:
                continue
            for t in toks:
                if WORD_RE.match(t):
                    counts[t] += 1
            if int(parts[0]) % 50 == 0:
                if len(held) < 300 and 3 <= len(toks) <= 14 and not NAMES.intersection(toks):
                    held.append(" ".join(toks))
                continue
            train.append(toks)
    return train, held, counts


def build_words(fw, heads, forms, tat_counts):
    """Merges the sources into one ranked list."""
    scores = {}
    for w, n in fw.items():
        scores[w] = max(scores.get(w, 0), n * 10)
    for w, n in tat_counts.items():
        if w in fw or w in heads or w in forms:
            scores[w] = scores.get(w, 0) + n
    # Wiktionary-only words have no corpus count: headwords count a little more than
    # generated inflection tables, and shorter words rank first among equals.
    for w in heads:
        scores.setdefault(w, 5)
    for w in forms:
        scores.setdefault(w, 1)
    rows = sorted(scores.items(), key=lambda kv: (-kv[1], len(kv[0]), kv[0]))
    PACKS.mkdir(parents=True, exist_ok=True)
    with open(PACKS / "kk_words.txt", "w", encoding="utf-8") as f:
        for w, n in rows:
            f.write(f"{w}\t{n}\n")
    print(f"kk_words.txt: {len(rows)} words ({sum(1 for w in rows if any(c in 'әіңғүұқөһ' for c in w[0]))} with Kazakh-specific letters)")
    return {w: i for i, (w, _) in enumerate(rows)}


def build_ngrams(train, held, vocab):
    bi = collections.defaultdict(lambda: collections.defaultdict(int))
    tri = collections.defaultdict(lambda: collections.defaultdict(int))
    top = {w for w, r in vocab.items() if r < 80000}
    kept = 0
    for toks in train:
        if not toks:
            continue
        kept += 1
        seq = ["<s>"] + toks
        for i in range(1, len(seq)):
            bi[seq[i - 1]][seq[i]] += 1
            if i >= 2:
                tri[seq[i - 2] + " " + seq[i - 1]][seq[i]] += 1

    def ok(w):
        return w in vocab

    rows = []
    for x in sorted(bi):
        if x != "<s>" and x not in top:
            continue
        c = bi[x]
        tot = sum(c.values())
        if tot < 2:
            continue
        best = [(y, k / tot) for y, k in sorted(c.items(), key=lambda r: (-r[1], r[0])) if ok(y)][:10]
        best = [(y, p) for y, p in best if p >= 0.004]
        if best:
            rows.append((x, best))
    n_tri = 0
    for ctx in sorted(tri):
        c = tri[ctx]
        tot = sum(c.values())
        if tot < TRI_MIN:
            continue
        best = [(y, k / tot) for y, k in sorted(c.items(), key=lambda r: (-r[1], r[0])) if ok(y) and k >= MINCOUNT][:TRI_TOP]
        best = [(y, p) for y, p in best if p >= 0.03]
        if best:
            rows.append((ctx, best))
            n_tri += 1
    with open(PACKS / "kk_ngrams.txt", "w", encoding="utf-8") as f:
        for ctx, best in rows:
            f.write(ctx + "\t" + " ".join(f"{y}:{max(1, round(p * 10000))}" for y, p in best) + "\n")
    held_vocab = []
    for s in held:
        toks = s.split()
        # Everyday sentences: at most one token outside the word list (a name or rare form).
        if sum(t not in vocab for t in toks) <= 1 and not NAMES.intersection(toks):
            held_vocab.append(s)
        if len(held_vocab) >= 300:
            break
    HELD.mkdir(parents=True, exist_ok=True)
    (HELD / "kk.txt").write_text("\n".join(held_vocab) + "\n", encoding="utf-8")
    print(f"kk_ngrams.txt: {len(rows) - n_tri} word + {n_tri} two-word contexts from {kept} sentences, {len(held_vocab)} held out")


def main():
    cache = Path(sys.argv[1]) if len(sys.argv) > 1 else Path(tempfile.gettempdir()) / "ios-keyboard-kk-build"
    cache.mkdir(parents=True, exist_ok=True)
    fw = read_frequency(cache)
    heads, forms = read_wiktionary(cache)
    train, held, tat_counts = read_tatoeba(cache)
    vocab = build_words(fw, heads, forms, tat_counts)
    build_ngrams(train, held, vocab)


if __name__ == "__main__":
    main()
