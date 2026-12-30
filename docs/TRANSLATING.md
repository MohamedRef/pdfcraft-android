# Translating PdfCraft X for Android

The interface is available today in:

| Language | Folder | Status |
|---|---|---|
| English | `res/values/` | Source language |
| العربية Arabic | `res/values-ar/` | Complete, with a full right-to-left layout |
| Español Spanish | `res/values-es/` | Complete, adapted from the translation credited in NOTICE. New strings await native review. |

**New languages are welcome**, and so is help improving the existing ones. A translation needs no
Kotlin, Java or Rust: it is one folder of XML files. Once the folder is in the app, the language
appears in **Settings › App › Language** and, on Android 13 and newer, in the phone's own
**App languages** screen. Right-to-left languages (Hebrew, Persian, Urdu and others) get a mirrored
layout from Android, as Arabic does.

All paths below are under `apps/pdfcraft-android/android/app/src/main/`.

## Start a new language

1. **Say you are on it.** Open an [issue](https://github.com/MohamedRef/pdfcraft-android/issues)
   titled `Translation: <language>` so two people don't translate the same language.
2. **Make the folder.** Name it `res/values-<code>`, where `<code>` is the two- or three-letter
   [ISO 639](https://en.wikipedia.org/wiki/List_of_ISO_639_language_codes) code: `values-fr`,
   `values-de`, `values-tr`, `values-fil`. For a regional variant add `-r` and the region:
   `values-pt-rBR`.
3. **Copy the English files.** Copy every `strings*.xml` file and `scanner_captions.xml` from
   `res/values/` into the new folder, keeping the file names.
4. **Translate the text between the tags.** Change only what sits between `>` and `</string>` (or
   `</item>`). Never change a `name="…"`.
5. **Delete strings marked `translatable="false"`** from your copy (the app name, for example).
   They stay as they are in every language.
6. **Check it** (see [Check a translation](#check-a-translation)) and open a pull request titled
   `feat(i18n): add <language> translation`.

A partial translation is welcome too: open it as a **draft** pull request. The tests below stay red
until every string is translated, because a half-translated screen mixes two languages. Anyone can
then help finish it in the same pull request.

## Rules for the text

- **Placeholders stay.** `%1$s`, `%2$d`, `%d` and `%s` are filled in by the app. Keep every one. The
  number says which value goes there, so you may move them to fit your grammar:
  `"%1$d of %2$d"` can become `"%2$d … %1$d"`.
- **Escapes stay.** Write an apostrophe as `\'`, a new line as `\n`, and a literal `%` as `%%`.
  Inside XML, `&` is `&amp;` and `<` is `&lt;`.
- **Plurals.** For a `<plurals>` entry, give every quantity your language uses
  (`zero`, `one`, `two`, `few`, `many`, `other`) and always `other`. The
  [CLDR plural rules](https://www.unicode.org/cldr/charts/latest/supplemental/language_plural_rules.html)
  list which ones each language needs. Arabic, for example, uses all six.
- **One word per thing.** The glossary at the top of `res/values/strings.xml` lists the terms the
  app uses (Highlight vs Highlighter, Contents vs Bookmarks, Recognize text…). Pick one word in your
  language for each and use it everywhere.
- **Arabic is standard Arabic** (فصحى مبسّطة) on every screen, never dialect. Highlight is تظليل, Highlighter
  is قلم تظليل, a star is تمييز, a folder is مجلد, a scan is مسح (plural مسحات) and Redact is حجب. Edit is تعديل,
  Crop is قص, Tap is اضغط, Bold is غامق, Opacity is العتامة, Landscape is أفقي and Portrait is رأسي. For a count
  in a plain string, put the number after its noun (عدد الصفحات: %1$d), which is right for every number.
  Separate counts with ، and not with ·, which reads as a zero beside Arabic digits.
- **Short labels.** Buttons and tabs have little room. If the literal translation is long, prefer a
  shorter common word.
- **Keep names as they are**: PdfCraft, PDF, the scanner looks (Magic Pro, Magic Color, No Shadow,
  Eco) and file formats.
- **No machine translation pasted unread.** Tools can help, but read every string in the app before
  sending it.

## Check a translation

From the repository root, see how complete each language is and which keys are still missing:

```sh
python3 scripts/translation_status.py        # a table of every language
python3 scripts/translation_status.py fr     # also lists the keys values-fr still needs
```

Then run the two translation tests, from `apps/pdfcraft-android/android`:

```sh
./gradlew :app:testDebugUnitTest --tests '*TranslationCompletenessTest*' --tests '*AppLanguageTest*'
```

`TranslationCompletenessTest` fails when a language misses an English string, keeps a string English
no longer has, changes a placeholder, or leaves out a plural's `other`. CI runs it on every pull
request.

To look at the result, build a debug APK (see [Build from source](../README.md#build-from-source)),
then choose the language in **Settings › App › Language**. Debug builds also have two
pseudo-languages in the phone's language list, *English (XA)* with accented, longer text and
*Arabic (XB)* with mirrored text, which show any text that is not translatable yet.

## Keeping a language up to date

New features add English strings. A pull request that adds one also adds it to every language
folder: translated where its author can, otherwise copied in English with a `<!-- TODO translate -->`
comment on the line above, and an issue labelled `translation` is opened for it. Language
maintainers can find these with `grep -rn "TODO translate" apps/pdfcraft-android/android/app/src/main/res/`.

## Store listing (optional)

The app's description for Obtainium and F-Droid style stores lives in
`fastlane/metadata/android/en-US/` (`title.txt`, `short_description.txt`, `full_description.txt`).
A translated copy goes in a folder named for the locale, such as `fastlane/metadata/android/fr-FR/`.
Screenshots and changelogs may stay English.

## How it works

- `app/build.gradle.kts` lists every `res/values-<code>` folder that holds `strings*.xml` and writes
  the list into `BuildConfig.LANGUAGES`. `AppLanguage.shipped` reads it, and the Settings language
  list is built from it, each language named in its own language.
- `generateLocaleConfig = true` puts the same languages into the manifest, so Android 13+ offers
  them under App languages. `res/resources.properties` names English as the default.
- `AppLanguageTest` checks that `AppLanguage.shipped` matches the folders.
