# Testing iOS Keyboard

Most of the keyboard is tested automatically on a desktop, with no phone needed. The tests run
the real keyboard service, with its real views and a real text field, under Robolectric. They
tap keys by sending touch events at the keys' real positions on screen, so a test types the way
a finger does.

## Run everything

```bash
./gradlew testDebugUnitTest
```

CI (`.github/workflows/build-apk.yml`) runs the same command before it builds any APK.
A failing test stops the build.

Run one class or one test:

```bash
./gradlew testDebugUnitTest --tests '*LayoutEditorTest*'
./gradlew testDebugUnitTest --tests '*CustomFontsTest.importChecksTheFile'
```

## What the tests cover

| Area | Tests |
| --- | --- |
| Typing with real taps: letters, shift, delete, space, return, numbers | `RealTapTypingTest`, `EndToEndTypingTest`, `RealUseTest`, `KeyboardInteractionTest` |
| Every Settings toggle changes the keyboard right away | `EveryToggleTest`, `ServiceSettingsTest`, `CustomisationTest` |
| Autocorrect, predictions and grammar | `AutocorrectAccuracyTest`, `PredictionAccuracyTest`, `PredictionEngineTest`, `GrammarCheckerTest`, `ContextFixesTest`, `ReturnPredictionTest` |
| Languages and layouts (every alphabet, CJK input, Kazakh layouts and RU/KZ typing) | `LanguagesTest`, `AlphabetCoverageTest`, `KazakhTest`, `CjkInputTest`, `CjkTypingTest`, `LayoutGeometryTest` |
| Glide typing | `GlideTypingTest` |
| Gestures: trackpad, two-finger select, undo/redo, delete | `GestureEditTest`, `CursorLoupeTest` |
| Emoji and emoji search | `EmojiSearchTest`, `EmojiCompletenessTest`, `EmojiKeyToggleTest` |
| Globe menu, Gboard-style symbols, Translate key, animation speed | `QuickMenuAndLayoutTest`, `TranslateKeyTest`, `TranslateDefaultsTest` |
| Dictation | `LiveDictationTest` |
| Packs that download on demand, the setup card, Downloaded Languages, updating from 1.5.8 | `TinyApkTest` |
| Settings app: pages, glass sheets, dialogs that fit, app language | `PagesTest`, `SettingsGlassTest`, `DialogFitTest`, `AppLanguageTest`, `SettingsScreenshotTest` |
| Layout Editor (drag to swap, presets) | `LayoutEditorTest` |
| Share links: export, import, Undo, bad links | `ShareSetupTest` |
| Custom key fonts: checks on the file, drawing, delete, share | `CustomFontsTest` |
| Updater picks the right APK (debug builds take debug APKs only) | `UpdaterApkChoiceTest` |
| Privacy: no API keys in backups or share links | `PrivacyTest` |
| Inline autofill style/request/layout/response lifetime/accessibility | `InlineAutofillStyleTest`, `StripLayoutTest`, `InlineAutofillBarTest`, `InlineContentClipViewTest`, `InlineAutofillServiceLifecycleTest`, `PasteChipAccessibilityTest`, `InlineAutofillShotsTest` |
| Quick paste contract and clipboard v2 privacy | `ClipboardHelperV2Test`, `QuickPasteContractTest`, `FieldPrivacyRuntimeTest`, `ClipboardPrivacyTest` |
| i18n, manifest/method XML and backup exclusions | `InlineAutofillPolicyTest`, `AppLanguageTest` |
| AI errors show friendly messages | `AiErrorsTest`, `GeminiClientTest` |
| Random taps never crash the keyboard | `MonkeyTest` |

## Benchmarks

These report numbers. They don't pass or fail:

```bash
# Per language: typos fixed, real words changed, next word in bar, keystrokes saved
./gradlew testDebugUnitTest --tests '*MultiLanguageReport*' -Dml.report=true
# English autocorrect, predictions, grammar, glide
./gradlew testDebugUnitTest --tests '*AutocorrectReport*' -Dac.report=true
./gradlew testDebugUnitTest --tests '*PredictionReport*' -Dpred.report=true
```

The latest numbers per language are in `docs/multilanguage-benchmark.txt`.

## Screenshots

The screenshot tests draw every screen in dark mode at phone resolution. They save the PNG files
only when you pass a folder:

```bash
./gradlew testDebugUnitTest --tests '*V160Shots*' -Dshowcase.dir=$PWD/marketing/screenshots/v1.6.0
./gradlew testDebugUnitTest --tests '*SettingsScreenshotTest.fullPage' -Dshowcase.dir=$PWD/marketing/screenshots/v1.6.0
```

Without the folder they still build and draw each screen, so a screen that crashes fails the run.

## On a real phone

The desktop tests can't feel vibration, hear sounds or see the phone's own blur. The debug APK also
includes a debug-only synthetic AutofillService and test form (`AutofillTestActivity`, in a separate
`:editor` process) restricted to that form, plus `DebugPrefsActivity` for QA preference changes; they
are not in release manifests. Check these by hand on a phone with the debug APK:

1. Install over 1.5.8. Settings, themes and learned words are still there.
2. Type a few sentences. The keys click and vibrate like iOS, and autocorrect and predictions work.
3. Switch to a new language with 🌐. The Downloading card shows, then autocorrect works in that language.
4. Hold 🌐. The menu shows Emoji, Translate and Floating Keyboard.
5. Settings › Key Font › Import Font… with a .ttf file. The keys use it. Delete it, and the keys go back to Default.
6. Settings › Layout Editor: drag a letter onto another, then type. The swapped keys type their new letters.
7. Settings › Share My Setup › Copy Link. Paste the link in a note, open it, and choose Use This Setup, then Undo.
8. Turn on Custom vibration with a long pulse. Every key feels the same.
9. In a text field, hold the space bar and move. The glass word bubble follows the cursor.

The debug app's updater only installs debug APKs. It also sees test pre-releases such as `v1.6.0-test`.
