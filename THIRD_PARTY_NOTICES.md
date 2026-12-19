# Third-party notices

## SymSpell
Spelling-correction algorithm (Symmetric Delete) ported to Kotlin in
`app/src/main/java/org/iosclone/keyboard/dictionary/SymSpellLexicon.kt`, and the
frequency word lists it ships with.
https://github.com/wolfgarbe/SymSpell — MIT License, Copyright (c) 2018 Wolf Garbe

```
Permission is hereby granted, free of charge, to any person obtaining a copy
of this software and associated documentation files (the "Software"), to deal
in the Software without restriction, including without limitation the rights
to use, copy, modify, merge, publish, distribute, sublicense, and/or sell
copies of the Software, and to permit persons to whom the Software is
furnished to do so, subject to the following conditions:

The above copyright notice and this permission notice shall be included in all
copies or substantial portions of the Software.

THE SOFTWARE IS PROVIDED "AS IS", WITHOUT WARRANTY OF ANY KIND, EXPRESS OR
IMPLIED, INCLUDING BUT NOT LIMITED TO THE WARRANTIES OF MERCHANTABILITY,
FITNESS FOR A PARTICULAR PURPOSE AND NONINFRINGEMENT. IN NO EVENT SHALL THE
AUTHORS OR COPYRIGHT HOLDERS BE LIABLE FOR ANY CLAIM, DAMAGES OR OTHER
LIABILITY, WHETHER IN AN ACTION OF CONTRACT, TORT OR OTHERWISE, ARISING FROM,
OUT OF OR IN CONNECTION WITH THE SOFTWARE OR THE USE OR OTHER DEALINGS IN THE
SOFTWARE.
```

## Vosk (offline dictation)
`com.alphacephei:vosk-android` — https://github.com/alphacep/vosk-api — Apache License 2.0.
Speech models are downloaded by the user from https://alphacephei.com/vosk/models
(Apache 2.0). JNA (`net.java.dev.jna`) — Apache License 2.0 / LGPL 2.1 dual licence.
`app/src/test/resources/audio/vosk_test.wav` is Vosk's sample recording (Apache 2.0).

## Word lists
- `assets/dictionaries/en_words.txt`, `en_glide.txt`, `en_ngrams.txt` combine:
  - the AOSP LatinIME English word list and next-word data (Apache License 2.0,
    © The Android Open Source Project), via OpenBoard / HeliBoard's aosp-dictionaries;
  - `tools/slang_en.txt` (modern / Gen Z words, written for this project);
  - SymSpell's
  `frequency_dictionary_en_82_765.txt` and `frequency_bigramdictionary_en_243_342.txt`,
  built from Google Books Ngram data (CC BY 3.0, https://creativecommons.org/licenses/by/3.0/)
  intersected with SCOWL (Spell Checker Oriented Word Lists, http://wordlist.aspell.net/);
  - word-pair and word-triple counts from the Tatoeba sentence collection
    (https://tatoeba.org, CC BY 2.0 FR, https://creativecommons.org/licenses/by/2.0/fr/).
    Only counts are shipped, not the sentences.
- `fr_words.txt`, `es_words.txt`: from SymSpell's `SymSpell.FrequencyDictionary`
  (fr-100k, es-100l), trimmed to 60,000 words.
- `de_words.txt`: German frequency list contributed in Coopsec161's fork.
- `it_words.txt`, `pt_words.txt`, `nl_words.txt`, `pl_words.txt`, `sv_words.txt`, `no_words.txt`,
  `da_words.txt`, `tr_words.txt`, `id_words.txt`, `uk_words.txt`, `ru_words.txt`: 50,000-word lists from
  [FrequencyWords](https://github.com/hermitdave/FrequencyWords) by Hermit Dave (word counts from
  OpenSubtitles 2018). Code MIT; the word lists are licensed
  [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/), and these trimmed copies are shared
  under the same licence.

Rebuild with `python3 tools/build_dictionaries.py <SymSpell files dir> <main_en_US.combined> <eng_sentences.tsv> app/src/test/resources/messages_en.txt`
(Tatoeba's `eng_sentences.tsv` from https://downloads.tatoeba.org/exports/per_language/eng/; the last file is the prediction test set, kept out of the counts).

- `kk_words.txt`, `kk_ngrams.txt` and `app/src/test/resources/pred/kk.txt` (Kazakh):
  - [FrequencyWords](https://github.com/hermitdave/FrequencyWords) `content/2018/kk/kk_full.txt`
    by Hermit Dave (code MIT, word counts from OpenSubtitles 2018 under
    [CC BY-SA 4.0](https://creativecommons.org/licenses/by-sa/4.0/));
  - English Wiktionary's Kazakh entries via [kaikki.org](https://kaikki.org/dictionary/Kazakh/)
    for headwords and inflected forms (Wiktionary text CC BY-SA 4.0);
  - [Tatoeba](https://tatoeba.org) Kazakh sentences (CC BY 2.0 FR) for usage counts and
    next-word contexts; sentences with id % 50 == 0 are held out for the tests and kept out
    of the n-grams.
  Rebuild with `python3 tools/build_kazakh.py [cache dir]`, then `python3 tools/packs_index.py`.


## Japanese and Chinese conversion
- `ja_kana.txt` (reading → words): from [JMdict](https://www.edrdg.org/jmdict/j_jmdict.html) by the Electronic
  Dictionary Research and Development Group, used under the
  [EDRDG licence](https://www.edrdg.org/edrdg/licence.html) (CC BY-SA 4.0), ranked by JMdict's frequency tags.
- `zh_pinyin.txt` (pinyin → words): from [CC-CEDICT](https://cc-cedict.org/) (CC BY-SA 4.0), ranked with
  FrequencyWords zh_cn counts (CC BY-SA 4.0). Rebuild both with `python3 tools/build_cjk.py`.

## AndroidX Autofill
Inline autofill V1 style and renderer helpers (`androidx.autofill:autofill:1.1.0`), used on
Android 11+ under the Apache License 2.0, © The Android Open Source Project.
https://developer.android.com/jetpack/androidx/releases/autofill

## Google ML Kit Translation
On-device translation (`com.google.mlkit:translate`), used under the
[ML Kit Terms of Service](https://developers.google.com/ml-kit/terms). Language packs are downloaded
from Google once, then translation runs offline.

## Other
- Apple Color Emoji font and iOS design references belong to Apple Inc.; this
  project is not affiliated with Apple.


## Unicode emoji data

`app/src/main/assets/emoji/emoji.tsv` is generated from Unicode's `emoji-test.txt` (version 16.0), © Unicode, Inc., used under the [Unicode License v3](https://www.unicode.org/license.txt).
