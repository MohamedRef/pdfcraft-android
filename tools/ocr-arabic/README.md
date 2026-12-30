# The Arabic recognition model

How `apps/pdfcraft-android/android/app/src/main/assets/ara.traineddata` was made (#1312). These
scripts run on a developer machine; nothing here runs in CI or in the app.

The model published by the Tesseract project (`tessdata_fast`, and `tessdata_best` too) knows only
٠ and ١ of the ten Arabic digits, so it can't write ٢ to ٩. This one is trained further from
`tessdata_best` (Apache-2.0) to know all ten, with a last layer as small as `tessdata_fast`'s, so it
is as quick and as small. It is Apache-2.0 like the model it comes from.

All training text is made up: words from the Tesseract project's own Arabic word list and random
numbers, drawn in fonts from Google Fonts (SIL Open Font License). No photo or document is used.

## Steps

With Tesseract 5.3.4 and its training tools (`apt install tesseract-ocr`), in a `work` folder:

1. `ld/`: from [langdata_lstm](https://github.com/tesseract-ocr/langdata_lstm), `radical-stroke.txt`,
   `Arabic.unicharset`, `Latin.unicharset` and `ara/`.
2. `fonts/`: the Arabic families of [Google Fonts](https://github.com/google/fonts) below, and their
   names, one a line, in `fonts.txt` (`text2image --fonts_dir fonts --list_available_fonts`).
   Amiri, Scheherazade New, Tajawal, Lateef, Harmattan, Reem Kufi, El Messiri, Mada, Lemonada,
   Changa, Aref Ruqaa, Mirza, Katibeh, Vazirmatn, IBM Plex Sans Arabic, Readex Pro, Alexandria,
   Rubik, Baloo Bhaijaan 2, Kufam, Marhey, Zain, Lalezar, Noto Naskh, Sans and Kufi Arabic.
   Almarai, Cairo and Markazi Text are kept for checking and never trained on.
3. Lines: `python3 gen_lines.py gt 40 0 6`, `... gt 40 1 14`, `... gt 40 2 8`, and
   `... gt 30 3 4` for numbers and dates printed with wide spaces, as on cards (#1316).
4. `./train.sh start`: the alphabet with the new digits, and a new last layer on the published one.
   Then `./train.sh round` from the last checkpoint, about 15 to 25 minutes each on four cores:
   sets 0 and 1 without the display fonts (Lemonada, Lalezar, Katibeh, Aref Ruqaa, Marhey, Baloo,
   Changa, Kufam, Reem Kufi, Noto Kufi) at a rate of 0.0004 and then 0.0001; and set 2 with 330
   files of the others at 0.0003. Then the same files with set 3 at 0.0003, about ten minutes, and
   with 130 files of set 3 at 0.0001.
5. `python3 pack.py <checkpoint> ara.traineddata`: the 8-bit model the app reads.

`pack.py` also gives the digits the direction of 0-9. With their own, Tesseract counts a number as
a left-to-right word when it guesses which way a line runs, and an Arabic line with a number and an
English word came out in reverse.

Training is not repeatable to the byte (it depends on timing), so the file in the repository is the
one that counts. After making a new one, raise `ScanTextLayer.ARABIC_MODEL`, so scans read with the
old one are read again.
