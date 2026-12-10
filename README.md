# OMR Scanner — Android app

A native Android app for teachers. Make an exam, print its OMR (bubble) answer sheets, then scan the filled sheets with the phone camera and get every student's marks. It works offline. With [Pythagoras](https://pythagoras.bd) it brings in an exam by its Sync QR, with every set's answer key, and sends the results to the website's result page; with [Lecturer.bd](https://lecturer-nine.vercel.app) it brings in your question papers and sends the results back. A document scanner for papers and ID cards sits on Home, under Other tools.

Kotlin · Jetpack Compose (Material 3) · CameraX · OpenCV 4.10 · Google ML Kit Document Scanner · Room · Retrofit

---

## Build and run

**Requirements:** Android Studio Meerkat (2024.3.1) or newer, JDK 17 (bundled with Android Studio), and a phone running Android 8.0 (API 26) or newer, with Google Play services. The document scanner needs Play services.

1. Open Android Studio → **File → Open** → choose this `OMRScanner` folder.
2. Let Gradle sync. The first sync downloads Gradle 8.11.1 and all libraries, including OpenCV (~30 MB) and ML Kit.
3. Connect a phone with USB debugging on, then press **Run ▶**.

From the command line:

```bash
./gradlew assembleDebug          # → app/build/outputs/apk/debug/app-debug.apk
./gradlew installDebug           # install on a connected phone
./gradlew test                   # unit tests, and every screen drawn to a picture (below)
./gradlew recordPaparazziDebug   # redraw the screen pictures in app/src/test/snapshots/images
```

**No Android Studio? Let GitHub build it.** The workflow `.github/workflows/build-apk.yml` tests and builds a debug APK on every push to `main`: open the **Actions** tab → the latest **Build APK** run → download **OMRScanner-apk** under *Artifacts*. Signed releases come from a version tag (see [Releases](#releases)).

---

## How it works for the teacher

The app is built for anyone to use: no tabs, plain words, one exam at a time, and one big button at the bottom of each screen for the thing to do next.

1. **My exams** (Home) lists the exams, newest first. Each card says what to do next ("Add the answer key", "3 sheets to check", "Send 8 results") or how it went ("28 scanned · average 72%"). With no exams yet it shows how the app works, in four steps. **New exam** is the big button at the bottom, Settings is the gear, and the document scanner is under **Other tools**.
2. **New exam** asks one thing first: where does the exam come from?
   - **From Pythagoras**: scan the exam's QR code (its Sync QR) or type its Exam ID and token (see [Pythagoras](#pythagoras)). Its answer keys, marking and students come with it, and the camera opens straight away.
   - **Make it here**: a name; the number of questions (MCQ, up to 100), the choices per question (2 to 6) and their letters (A B C D, ক খ গ ঘ or 1 2 3 4; Bangla letters print the whole sheet in Bangla), and how many question sets the paper has, any number from 1 (everyone gets the same paper, no set code on the sheet) to 899 (set codes 101 to 999); then the students: how many, or **the same class as an earlier exam** (a chip for each earlier exam's class list with names in it, newest first), which brings its rolls and names. A picture of the sheet follows every choice. It opens with your last exam's choices (never its name), so the exam you usually make is a name away.
   - **From Lecturer.bd**: pick a final question paper, with its keys and students; its questions and choices (4 each) are the paper's. Signed out, the sign-in opens first.

   More questions, more choices or a longer roll number make the bubbles smaller. A sheet is refused only when they'd get too small to fill and scan well (under about 3.4 mm), and the app says how many questions do fit: for example 100 questions of 6 choices need the set code off, or at most 82 with it.
3. **An exam** is its steps in the order they're done, each ticked off when it is, with the results under them:
   1. **Print the OMR sheets**: a picture of the sheet, then **Print** (Android's print dialog, which can also save a PDF) or **Share** (to send the PDF to a print shop). Under **Sheet options**: questions, choices, language, roll digits, set code, name lines, school name. There's one A4 sheet per student, and the options lock once sheets have been scanned, because the scanner reads by them. The sheet is as tall as its questions need: its box and the bottom corner squares sit right below the last question, at the top of the page, so a short exam's leftover paper is outside the squares (cut it off if you like).
   2. **Answer key**: tap the right answer for each question (one key per set; the chips at the top switch sets). An exam from Pythagoras gets its answers from the website; on any other exam, **Or fill it in from** under the questions brings them from Pythagoras (by the exam's QR code or Exam ID) or copies every set from a question bank. The key needn't come first: sheets can be scanned before it (see below).
      - **A sheet you fill in** (exams made here): fill in one OMR sheet with the right answers and its set code, and scan it. The card on the scanner says how many answers it read ("Set 102's answer key · 28 of 30 answers read") and which questions it couldn't: left empty, or filled twice. Its set is the one read; tap another if that's wrong, or the one to use when the set code couldn't be read. A set the exam doesn't have yet is offered as **Add set 105**, and a set with answers already says so, and its button says **Replace**. Taking it shows the green tick. With gaps, the answer key screen opens on that set, its unread questions marked in amber to tap in; otherwise the scanner waits for the next set's sheet, until every set has answers. Nothing is saved as a student's sheet.
   3. **Scan the sheets**: hold the phone over a sheet. It finds the four corner squares, reads the sheet by itself when steady (or press the round button), buzzes, shows the student's name and marks, then waits for the next sheet, so a stack goes quickly. **Its sounds tell you how a sheet went without looking**: one beep, saved with nothing to check; two beeps, scanned already; a low falling tone, something to put right. They play at the media volume (the volume keys set it while scanning), on vibrate too, and the scanner says so if the media volume is off. Turn them off in Settings (**Scan sounds**); turning them on there plays all three. A sheet it can't be sure of isn't saved: one printed for another exam, one it can't tell which way up, or one too creased for its bubbles to line up. The screen says why, and you scan it again.
      - **The frame tells you what it sees, at a glance.** While it looks, white corners wait in the sheet's shape with a line of light passing down them. When it finds all four corner squares, the corners turn sky blue and spring onto them, and follow the sheet as you move; held still, the sheet's outline draws itself in as it gets ready to read. Then **the whole screen takes the colour of how the sheet went, and a sign draws itself on the sheet**: a flash of **emerald green** and a bold **tick**, read and saved; **violet** and a round arrow, the same sheet scanned again; **red** and a **cross**, something on the sheet to put right, with the panel to put it right open below (the cross shows over it for a moment, then fades). The signs tell them apart without the colours too. Orange with a little shake means the phone needs moving (the status says how). With Android's **Remove animations** setting on, the colours still change but nothing moves.
      - **Hold the phone any way**: upright, sideways or upside down, over a sheet lying any way round. The words and buttons turn to read upright (held sideways, the round button goes down the side), as in a camera app.
      - **A sheet scanned already isn't saved again.** Shown again (the same roll, set and answers), it says "Scanned already · not saved again", with **It's another student's** in case one student filled in another's roll (type the right roll, and it's saved). On an exam without roll numbers it offers **Save anyway** instead, since two full-mark sheets look alike.
      - **Scanned again, the fuller reading wins by itself.** The usual reason to scan a sheet again is a light mark the first scan missed. When the same student's sheet (its roll, its set) reads a question that was blank on the earlier scan, and nothing else differs, the new reading takes the earlier scan's place without asking: the tick, and "Scanned again: Q12 read this time" on the card, so you see what changed. Answers you corrected on the earlier sheet stay as you set them. The other way round, a mark the earlier scan read and this one missed, the earlier scan stays ("Q12 wasn't seen this time; the earlier scan has it"), so a weaker scan never wipes out an answer. More than three such questions, or a mix of both, asks instead. On an exam without roll numbers it always asks: a sheet with nearly the answers of one saved before (a light mark read differently) is held, violet, to **Replace the earlier scan** or, for another student's, **It's another sheet**.
      - **A wrong roll or set is put right there and then**, while the sheet is still in your hand. A roll or set code with a digit not read (a column with two or more bubbles filled, even one lighter than the other, or none), or a set the exam doesn't have, turns the screen red and holds the sheet before it's saved: type the roll or tap a student (every roll the filled bubbles could make comes first, then students not scanned yet), or tap the set (each with the marks it would give). Any roll read in full is taken, on the class list or not (one not on it is shown by its number); only an exam from Lecturer.bd, whose website takes just its own students, holds a roll not on its list. A sheet kept with **Save, check later** and scanned again goes red again, and putting it right then replaces that copy, never adding a second. As you type it says whose roll it is, or what's still wrong. On an exam set to choose two answers on each sheet (Exam settings), a question with two answers filled holds the sheet too: tap the answer that counts, or **Neither** (no marks for it). **Save, check later** keeps the sheet as read, to fix on its sheet screen (never under a roll another sheet has); **Don't save** drops it.
      - **No two sheets share a roll.** A roll another sheet has asks before anything is saved, and shows both scans' marks and which answers read differently. Reading one paper twice can change how a light mark is seen (blank or filled, one or two filled), never turn one answer into another: a few light marks read differently is the same paper, violet; an answer changed (B on one scan, D on the other) means two papers, red. **Replace the earlier scan** if it's the same student's sheet scanned again: the new reading takes the old one's place, and on Pythagoras the result is sent again. For two papers, check the name written on the one in your hand. **Change the roll** if it's another student's: the roll box opens to type their roll or tap them. **This one is Rahim's** if it's that roll's own student, and the sheet scanned before was the one filled in wrong: this one takes the roll, and the earlier sheet keeps its answers and photo but goes to the top of the list to check, its roll to be given ("Roll 105 is filled in on it, but it's Rahim Uddin's roll"); on Pythagoras its result comes off the website until it has its own. The likelier choice comes first. Going back or closing the scanner doesn't save it beside the other; it says it wasn't saved. On a sheet's screen, giving it a roll another sheet has offers to replace that sheet, rather than keep both.
   4. **Results on Pythagoras**, on an exam from there: each marked sheet goes to the website by itself, a few seconds after it's scanned, so students can look it up (see [Pythagoras](#pythagoras)); the scan screen says how many are there. Without internet they wait on the phone and go when it's back. A sheet deleted here, or whose roll or set is corrected, has its old result taken off the website.
   5. **Publish for students**, on an exam from Pythagoras: **Publish** lets the students see their results at `pythagoras.bd/result` now, without opening the website (after a "Publish the results?" check). It says when they're already published, or from when. **Send to Lecturer.bd**, on an exam from there: its button ("Send 8") sends the checked results Lecturer.bd doesn't have yet. Either way, sheets that need a look, or wait for the answer key, go once they're ready.

   **With the answer key in, each sheet is marked as it's scanned. Without it, scan first:** each sheet is saved as read ("Saved · marked once the answer key is in"), shows "No key yet" in the results, and isn't sent anywhere. The moment the key comes, every waiting sheet is marked at once, and the app says how many. The key can be typed in, copied from a question bank, or brought from Pythagoras.
4. **Results** list every student with their marks, each with a slim bar of them: red under 40% of full marks, amber under 60%, green from there. **By roll** or **By position** (the same choice as the result sheet's): by position, the highest marks come first, each with its place (1st, 2nd, 2nd, 4th: equal marks share one). Sheets that need a look come first either way, with the reason ("Check roll", "Check set", "Same roll"), and without a place, since their marks may still change: the sheet screen shows each answer (the right one ringed in green), lets you tap a bubble to fix a misread mark, choose the right student or set, see the photo, **scan the sheet again** (its new reading replaces the old one), or delete the sheet. **Scan more sheets** adds the rest of the stack. **Share** sends a CSV; **Question analysis** shows the hardest questions and the spread of marks.

   **Result sheet** makes the class's results an A4 PDF to share, print or save to Downloads. It has "পিথাগোরাস" at the top (the heading can be changed), then the exam's name and details, the examinees, full marks, highest and average, and a line for each student: roll, name, right, wrong, blank, multiple, score (with a slim bar of how much of the full marks it is) and position. The first three places get gold, silver and bronze. Equal marks share a position (1, 2, 2, 4). It lists the students by roll or by position. A long class runs over several pages, each with the table's heading row and a page number. Sheets still waiting for their answer key aren't on it, and the screen points to any sheet that needs a look first.
5. **Exam settings** (the gear on an exam): its name and class, the students, what two answers on one question mean (counted wrong as in board exams, or your choice on each sheet), and deleting the exam.

   **Students** is the class list as text, one student per line. A line starts with the student's roll when your school has its own (`105 Rahim Uddin`, `105, Rahim Uddin`, a numbered list's `1. 105 Rahim Uddin`); a line with just a name takes the next roll, so a plain list of names counts 1, 2, 3. A list pasted from Excel works too: in each row the name is the first cell that isn't a number, the roll the number before it, and the rest (a phone number) is left out. Bangla digits count. The line under the box says what it read ("28 students · rolls 101 to 128") or what's wrong: a roll on two lines, or one longer than the sheet's roll, with an offer to give the sheet's roll more digits while nothing is scanned (sheets printed before need printing again). **Copy from another exam** fills it with an earlier exam's class list.

How a sheet is marked: two firm marks on one question count as wrong by default; a much lighter second mark on a question counts as rubbed out; a blank question gets 0. Not so in the roll and the set code: there a second bubble filled, however much lighter, holds the sheet to check, and only a mark as faint as an eraser leaves is ignored. An exam from Pythagoras brings its own marks per right answer and its deduction per wrong one, and shows marks the same way the website does (for example 23.75/30).

### Screen pictures

| Home | An exam | Scanning | Checking a sheet |
|---|---|---|---|
| ![Home](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_home_1-home.png) | ![An exam](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_examWithResults_3-exam.png) | ![Scanning](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_scanRead_6-scan-read.png) | ![Checking a sheet](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_sheetToCheck_7-sheet-check.png) |

| The class list | Scanning the answer key | Its gaps to tap in |
|---|---|---|
| ![The class list](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_students_9-students.png) | ![Scanning the answer key](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_scanKey_6-scan-key.png) | ![The key's gaps](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_answerKeyScanned_4-answer-key-scanned.png) |

| Scanned again, a light mark read | Scanned again, a mark missed | Two papers with one roll |
|---|---|---|
| ![Scanned again, a mark read this time](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_scanAgainReadMore_6-scan-again-read-more.png) | ![Scanned again, a mark missed this time](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_scanAgainReadLess_6-scan-again-read-less.png) | ![Two papers with one roll](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_scanCheckSameRollOtherStudent_6-scan-check-same-roll-other.png) |

`app/src/test/java/com/omrscanner/app/ScreensTest.kt` draws every screen with sample exams on a 360 × 800 dp phone ([Paparazzi](https://github.com/cashapp/paparazzi), no phone or emulator needed), and `SheetsTest.kt` draws the OMR sheet itself, exactly as it prints:

| English, 30 questions | Bangla, 50 questions | 100 questions |
|---|---|---|
| ![English OMR sheet](app/src/test/snapshots/images/com.omrscanner.app_SheetsTest_english_sheet-english-30.png) | ![Bangla OMR sheet](app/src/test/snapshots/images/com.omrscanner.app_SheetsTest_bangla_sheet-bangla-50.png) | ![100-question OMR sheet](app/src/test/snapshots/images/com.omrscanner.app_SheetsTest_hundred_sheet-english-100.png) |

It draws the result sheet the same way, page by page:

| Result sheet, one page | A big class, page 2 of 3 | The result sheet screen |
|---|---|---|
| ![Result sheet](app/src/test/snapshots/images/com.omrscanner.app_SheetsTest_resultSheet_results-26.png) | ![Result sheet, page 2](app/src/test/snapshots/images/com.omrscanner.app_SheetsTest_resultSheetNextPage_results-66-page-2.png) | ![The result sheet screen](app/src/test/snapshots/images/com.omrscanner.app_ScreensTest_resultSheet_8-result-sheet.png) |

`docs/DocScreensTest.kt` draws the document scanner's screens the same way, with sample scans:

| Documents | A document | A page | Trim & straighten | Share as PDF |
|---|---|---|---|---|
| ![Documents](app/src/test/snapshots/images/com.omrscanner.app.docs_DocScreensTest_documents_10-documents.png) | ![A document](app/src/test/snapshots/images/com.omrscanner.app.docs_DocScreensTest_document_11-document.png) | ![A page](app/src/test/snapshots/images/com.omrscanner.app.docs_DocScreensTest_page_12-page.png) | ![Trim and straighten](app/src/test/snapshots/images/com.omrscanner.app.docs_DocScreensTest_trim_13-trim.png) | ![Share as PDF](app/src/test/snapshots/images/com.omrscanner.app.docs_DocScreensTest_export_14-export.png) |

`gradlew recordPaparazziDebug` writes the pictures to `app/src/test/snapshots/images`; the normal test run draws them too, so a screen that can't be drawn fails the build.

### Document scanner (Home → Other tools → Scan documents)
- **Scan pages** opens Google's ML Kit scanner (live edge detection, auto-capture, crop handles, perspective correction, gallery import; on the phone). Before the first scan, and on the empty screen, three tips for a sharp scan: a darker surface behind the paper, the whole page in view, no shadow across it.
- **Scan ID card** captures the front and then the back, and puts both on **one A4 page at true card size** (85.6 × 54 mm), so a printout works as a photocopy.
- **Pages come out like good photocopies.** Each page's own lighting is worked out and divided away, so shadows, yellow paper and dim corners go and the paper turns white; then the contrast is stretched from the darkest ink and the text sharpened. Four looks: **Clean** (colour kept, the default), **Grey**, **B & W** (black text on white: no speckles, thick strokes stay solid, fine strokes and dots stay) and **Original**. A look is drawn when the page is shown, never saved over the picture, so it can be changed any time.
- **Pages come out upright.** Each new page is checked for which way up its text is (Bangla by where the মাত্রা sits in each line, English by letters rising above the line against those dropping below), and turned if it was scanned sideways or upside down. Only when the text is sure: a form or a photo it can't read stays as it is. A banner says what was turned, with **Undo**; Settings → Documents turns it off.
- **Documents:** a card per document with its first page. Long-press or ⋮ to share, rename or delete; a search box once there are six or more.
- **A document:** its pages numbered in the order the PDF follows. **Hold a page and drag it** to move it (TalkBack: the page's Move earlier / Move later actions). ⋮ adds an ID card, reverses the order, shares the pages as photos, or deletes the document.
- **A page:** swipe between pages, pinch or double-tap to zoom, **hold to compare** with the page as scanned. Under it, each look drawn on that very page, and **Use for all pages**. Tools: **Trim**, **Turn**, **Retake** (scan just that page again; it keeps its place and look), **Delete**.
- **Trim & straighten:** drag the four corners onto the paper's corners (a magnifier shows the corner close up), and turn the slider (±15°) until the lines lie level. **Auto** finds the paper's edges and the angle; **Reset** undoes both. Kept beside the picture, so it can be changed later.
- **Share as PDF:** a name; **For WhatsApp** (150 dpi), **Standard** (200 dpi) or **For printing** (300 dpi), each with what the PDF will weigh, measured on the document's own pages; page size (A4, Letter, Fit to scan); page numbers. Then **Share PDF**, **Save** to `Downloads/OMR Scanner`, or **As photos** (a JPG per page). The app writes the PDF itself: colour and grey pages as JPEG, black-and-white pages at one bit a pixel, so a B & W page at 300 dpi stays near 100 KB even when packed with small text.

### Settings
**Your school**: the name printed on new sheets. **Scanning**: whether it takes the photo by itself. **Documents**: whether new pages are turned upright by themselves. **Websites**: the Pythagoras website an Exam ID is looked up on (pythagoras.bd unless changed), and the Lecturer.bd account (tap to sign in or out). Under **Advanced**: the steepest angle a photo may be taken at (default 25°), how much lighter a mark must be to count as rubbed out (default 55%), the Lecturer.bd address, and your own question-bank server.

---

## The sheet

The sheet is 1000 units wide (A4's width) and as tall as its questions need, at most 1414 (A4's height). It's printed at the top of an A4 page.

- **Four corner squares**, 40 units, centred 50 units in from the sheet's edges, with at least 20 units of blank paper round each. The bottom two sit right below the content, so everything the scanner reads lies between the four.
- **The orientation mark**: a small square beside the top-left corner square. It tells the scanner which way up the sheet is, however the phone is held.
- **The layout code**: 19 small squares in a row between the bottom corner squares. Reading left to right:
  - a filled guard square at each end;
  - questions − 1 (7 bits), choices − 2 (3 bits), roll digits (4 bits), set code (1 bit) and name lines (1 bit);
  - an even-parity bit.

  The scanner compares the code with the exam's own layout, so a sheet printed for another exam is refused instead of being read at bubbles that aren't there. A single misread square fails the parity check.
- **Older sheets.** The full-page sheet printed by app 1.2 and before (no code; corner squares at the foot of the page) is still read. The scanner tells the two designs apart by whether the code row is there.

`omr/SheetLayout.kt` is the single source of truth for where everything is. **The same object prints the sheet (`SheetPdf`) and reads it (`OmrReader`)**, so they cannot drift apart. The Pythagoras website's `appSheet.ts` is a port of it, checked number by number.

## How OMR reading works

```
camera frame ─▶ grey, reduced to 1200 px ─▶ ink: darker than half the paper around it (a shadow's edge isn't ink)
            ─▶ solid, squarish blobs ─▶ the biggest, checked again on the full frame: a square fills about
               2/3 of the circle round it (less at a slant), a filled bubble 3/4 or more
            ─▶ the 4 similar squares forming the largest quad = corner squares, each centre to a fraction of a pixel
            ─▶ the small square beside one of them = top-left (any turn of the phone)
            ─▶ the camera's lean, from the perspective (steeper than the setting: "hold the phone flatter")
            ─▶ perspective transform onto the sheet's own units
            ─▶ the code between the bottom squares: which design and layout (another exam's → refused)
            ─▶ corner squares and orientation mark checked where they should be
            ─▶ each row of bubbles moved onto its printed rings: first on its own, then by one smooth shift
               over the whole sheet (paper that bends, curls or twists), then each row near that
            ─▶ refused if the rings don't line up, or the grid ends elsewhere (a sheet a question or a choice off)
            ─▶ each bubble's darkness against the blank paper in the gaps beside it:
                 none ≥ 0.28 over the row's emptiest → blank · one → answer · every bubble filled → double
                 two → lighter < erase ratio × darker ? erased (ignored) : double
                 a roll or set-code column: two or more ≥ 0.28 → that digit not read ("?"), never erased;
                 the digits filled are kept, so the check offers every roll or set they could make
```

### Tested on simulated photos

`app/src/test/java/com/omrscanner/app/OmrSimulationTest.kt` runs the app's own detector and reader on the JVM, with desktop OpenCV:

1. It prints sheets with `SheetPdf` and fills them in. Most questions get one firm mark; some are blank, double, erased and re-marked, or have every bubble filled. Names are written in the name boxes and digits above the roll grid. `aSecondBubbleInARollOrSetColumnIsNeverMissed` also fills a second, lighter bubble in a roll or set-code column, which must leave that digit not read (both digits offered), never read as one of them.
2. It photographs them as a phone would:
   - the camera leaning up to 25° and turned any way (mostly upright, sometimes upside down or sideways); `sheetsReadTurnedAnyWay` also reads every sheet upright, upside down, sideways both ways and at four angles between;
   - paper bent and twisted by up to 4 mm, and a slightly bent lens;
   - uneven light and shadows with soft or sharp edges;
   - blur and sensor noise.
3. It reads each photo and holds the reader to one rule: every photo is read exactly right (every answer, the roll and the set code) or refused, never read wrong.

At 25 photos per case (592 photos), nothing was read wrong:

| Photos | What happened |
|---|---|
| New sheet, ordinary conditions | 134 of the 135 big enough to read came out right (one wasn't found) |
| New sheet, hard conditions | 63 of 67 right; the other 4 refused |
| Old full-page sheets | every readable one right |
| Sheets printed for another exam, including ones just a question or a choice off | all 235 refused |

Squares under 20 pixels across, about half a pixel per unit, are too small: the app asks you to come closer. The corner squares were found to within 0.8 px in ordinary conditions, and 1.2 px in hard ones.

```bash
OMR_SIM_PHOTOS=25 ./gradlew testDebugUnitTest --tests '*OmrSimulationTest'   # 3 per case by default
```

`OMR_SIM_ONLY=30x4` runs one layout, and `OMR_SIM_SAVE=1` keeps unread photos in `app/build/omr-sim`. The test also prints how dark the reader measured empty bubbles, erased marks and pen fills: about 0–0.09, 0.08–0.27 and 0.38–0.86. `OmrReader`'s thresholds sit in those gaps. (`tools/omr_simulation.py` ports the reader of app 1.2 and before.)

### The document scanner, tested the same way
`app/src/test/java/com/omrscanner/app/docs/` draws pages of Bangla (in the Kalpurush font) and English text, with headings, tables and thick rules, and "photographs" them: light falling off across the page, a shadow, yellowish paper, blur, noise; for trimming, lying at a slant on a desk.
- `CleanTest`: **Clean** turns at least 98.5% of the paper white (97% under a deep shadow) and keeps the text dark; **B & W** keeps every mark of the text (dots, decimal points, hairlines) and the thick rule solid, with no specks, and strokes as thick as printed.
- `OrientationTest`: 120 pages turned every way, at text sizes from 8 to 16 pt and some tilted a little, must come out right at least 95% of the time and **never be turned wrong**; a page of only a few lines is never turned wrong either, and pages with no text are left alone.
- `PageGeometryTest`: the page's corners found within 2% on dark, grey and light surfaces; a page already cropped is never cut into; crooked text levelled within 0.3°; a turned page trims the same as it shows.
- `PdfWriterTest`: the PDFs open in an independent reader (Apache PDFBox) with the right pages, title and page numbers, and each page draws what was put on it; a page packed with small text at 300 dpi in B & W stays under 130 KB.
- `DocScreensTest`: the document screens drawn with these pages.

### Printing tips
- Print at **100 % / actual size** on A4 with a laser printer. Don't use "fit to page".
- Keep the four black corner squares, the small square next to the top-left one and the row of small squares between the bottom ones clear of writing. The blank paper below the sheet can be cut off.
- Students should fill bubbles fully with a black or dark-blue pen.

---

## Question bank API

Answer keys can be filled from a question bank: your Lecturer.bd papers when signed in there, or your own server, set in **Settings → Advanced → Question bank server**, which implements:

```
GET {url}/papers?q=physics
→ [ { "id": "qb1", "title": "Physics · Unit 3", "code": "QB-PHY-0311", "subject": "Physics",
      "questions": 30, "options": 4, "setCount": 320, "firstSet": "101", "lastSet": "420",
      "author": "Md. Rahman", "updated": "Nov 5, 10:42 AM" } ]

GET {url}/papers/{id}
→ { "id": "qb1", "title": "…", "code": "QB-PHY-0311", "questions": 30, "options": 4,
    "sets": { "101": [2,0,3,1,…], "102": [1,1,0,3,…], … } }      // option index per question, 0 = A
```

The client lives in `data/bank/QuestionBank.kt` (`RemoteQuestionBank`).

---

## Pythagoras

[Pythagoras](https://pythagoras.bd) makes the question papers (with up to hundreds of shuffled sets) and keeps each one as an exam with an **Exam ID**, every set's answer key, its marking and its class. Its OMR sheets are this app's own sheet, drawn from the same numbers (the website's `src/lib/omr/appSheet.ts` is a port of `SheetLayout.kt` and `SheetPdf.kt`), so sheets printed from the website or from here scan the same.

1. **New exam → From Pythagoras**: **Scan the QR code** (the Sync QR) on the exam's sync card (Google's code scanner, from Play services), or type the Exam ID and token printed on it. The exam comes set up: its sheet (questions, choices, a 3-digit roll and set code, name lines, Bangla or English letters), every set's key, the marks per right and wrong answer, and the class list. The camera opens at once. Bringing the same Exam ID in again updates that exam (new keys, marking and students) instead of adding a second one.
2. Scan the stack; **Scan more sheets** adds the rest later, and a sheet can be **scanned again** from its own screen. Every roll read in full is taken, on the class list or not; one not on it (or with no class list on the website) is shown by its number.

   **No internet in the exam hall?** If the website can't be reached, **Scan now, get the answers later** starts the exam anyway:
   - **Before:** say how many questions and choices the paper has. The first sheet scanned corrects that from its own code if it's wrong.
   - **Meanwhile:** the sheets are saved as read.
   - **Once online:** **Get the answers** on the exam's page brings its keys, marking, class list and name, and marks every sheet scanned so far.

   **An exam made on the phone** can take a Pythagoras exam's answers later too: **Answer key → Or fill it in from → Pythagoras**. Its sheets must be the website's sheet: the same questions, choices and grids.
3. **The results go to the website by themselves** (`data/pythagoras/ResultSync.kt`; the exam's last step, **Results on Pythagoras**, says how it stands). Each sheet goes a few seconds after it's marked, so a stack being scanned goes up in batches, and again whenever its marks change: a bubble fixed, its roll or set corrected, its answer key changed, the two-answers rule changed. A sheet waits while it needs a check, or while its set's answer key is still being typed in on the phone (a key from the website goes as it is); **Send now** sends those anyway. Without internet the sheets wait on the phone and are tried again, every 10 seconds at first and then less often, up to every 2 minutes, and whenever something changes; a refusal (a wrong token, an exam no longer on the website) waits for **Try again**. A sheet counts as sent only if it didn't change on its way. The website keeps one result per set code and roll, so a sheet sent again replaces its earlier result.

   **Taking results off.** A sheet deleted on the phone has its result taken off the website, and so does a sheet's whose roll or set is corrected after it was sent (it goes again under the right ones once it's ready; if it then needs a check, nothing of it is there until it's fixed). Each sheet remembers the set, roll and scan time its result went with (`sentSet`, `sentRoll`, `sentScannedAt`; a deleted one waits in the `removals` table), and the website removes a result only while it still holds that very scan, so another phone's scan of the same roll is never touched. A website older than this app doesn't take removals; they wait until it does.

   Students look theirs up at `pythagoras.bd/result` with the Exam ID, their set code and roll, **once the exam's results are published**: from the phone (the exam's step 5, **Publish**), at the publish time set with the question paper, or with **এখনই প্রকাশ** on the website's OMR উত্তর page. Before that the page says when they'll be out. The website's OMR উত্তর page also lists every result the phones have sent, best first, with names, positions and a CSV download; it refreshes itself while sheets are being scanned.

The API needs no sign-in: each exam's token, from its Sync QR, opens only that exam.

```
GET  /api/omr/keys?examCode=&token=   → { schema: "omr-keys-v1", examCode, title, numQuestions, optionsPerQuestion,
                                          marksCorrect, marksWrong, sets: [{ setCode, answerKey }], className?,
                                          students?: [{ roll, name }], sheet?: { rollDigits, setCode, nameFields, labels, language },
                                          publish?: { at } }
POST /api/omr/results  { examCode, token, results: [{ setCode, rollNumber, answers, multiMarked, correctCount,
                         wrongCount, blankCount, multiMarkCount, score, scannedAt }],
                         removed?: [{ setCode, rollNumber, scannedAt }] }   → { saved, inserted, updated, removed, publish: { at } }
POST /api/omr/publish  { examCode, token, publish: true | false }   → { publish: { at } }   (at: ISO time, or null when hidden)
```

`answerKey[i]` and `answers[i]` are the option of question i + 1 (0-based); an answer is -1 when blank or filled twice (`multiMarked` says which). The counts don't overlap, and `score` is the marks the website shows and ranks by. The client is `data/pythagoras/PythagorasApi.kt`. Database version 3 adds the exam's website, Exam ID, token and marking; version 4 what the website holds for each sheet, deleted sheets' results to take off, and whether the results are published; version 5 each document page's trim and straightening (migrations in `AppDatabase.kt`; every version's layout is kept in `app/schemas`, and `MigrationTest` runs the upgrades from 3 and from 4 on SQLite and checks each ends up as a new install's).

## Lecturer.bd

Teachers on [Lecturer.bd](https://lecturer-nine.vercel.app) make their question papers there (sets shuffled from their question bank) and use this app to scan the answer sheets.

1. **Settings** (the gear on Home) **→ Websites → Lecturer.bd**: sign in with the same mobile number and password as on the website. The session token is kept in its own preferences file, left out of backups (`res/xml/backup_rules.xml`, `data_extraction_rules.xml`). While signed in, the question bank is the teacher's final Lecturer.bd papers.
2. **New exam → From Lecturer.bd**: pick a final paper. The exam comes set up: the answer sheet as Lecturer.bd lays it out (Bangla labels, roll digits, set-code grid), the students by roll, and every set's key. Picking the same paper again opens that exam.
3. Print the sheets, scan them, check the unclear ones.
4. **Send to Lecturer.bd** (the exam's last step) sends the checked sheets Lecturer.bd doesn't have yet. Lecturer.bd marks each one again itself against its set's key (with its own negative marking) and answers sheet by sheet; refused ones (an unreadable roll, a set code not on the paper) are listed. A sheet changed afterwards is sent again with the next upload.

The API (Lecturer.bd's `src/server/omr-api.ts`), always with `Authorization: Bearer <token>` after signing in:

```
POST /api/omr/login              { identifier, password }  → { token, teacher: { name, handle } }
POST /api/omr/logout             → 204
GET  /api/omr/papers?q=          → [PaperSummary]          (final papers with MCQs)
GET  /api/omr/papers/{id}        → Paper + layout { labels, language, rollDigits, setCode, institution, examName }
                                          + students [{ roll, name }]   (rolls padded to rollDigits)
POST /api/omr/papers/{id}/results { sheets: [{ roll, setCode, marks, scannedAt }] }   (marks in MarkCodec form)
                                 → { saved, sheets: [{ roll, ok, name, score, total } | { roll, ok: false, error }] }
```

The client is `data/lecturer/LecturerApi.kt`. Database version 2 adds `exams.remotePaperId` and `sheets.uploadedAt` (migration in `AppDatabase.kt`).

## Releases

`.github/workflows/release.yml` builds a signed release APK on a version tag (`git tag v1.1.0 && git push origin v1.1.0`) and attaches it to a GitHub Release as `omr-scanner.apk`, so `https://github.com/maannnaan/OMR/releases/latest/download/omr-scanner.apk` is always the newest. Every release must be signed with the same key, or phones refuse the update. The workflow takes it from four repository secrets: `OMR_KEYSTORE_BASE64`, `OMR_KEYSTORE_PASSWORD`, `OMR_KEY_ALIAS`, `OMR_KEY_PASSWORD`. To build a signed release locally, put a `keystore.properties` (`storeFile`, `storePassword`, `keyAlias`, `keyPassword`; ignored by git) beside this README and run `gradlew assembleRelease`. Release builds carry only the phones' native libraries (arm64-v8a, armeabi-v7a).

### Installing, and Google Play Protect

On the phone, open the link above, download `omr-scanner.apk` and open it. Android asks once to allow installing from that app (the browser or Files). Play Protect checks every app installed from outside Google Play, and may say one of these:

- **"Play Protect hasn't seen this app before"** (a new version, before anyone has had it checked): tap **Scan app**. It is checked, then installed.
- **"This app is unknown to Play Protect… send it to Google for a security check"**: tap **Send this time**. After the check the message stays away.
- **"Unsafe app blocked"** or an unknown developer: tap **More details → Install anyway**.
- **"This app was built for an older version of Android"**: shown when an app targets an Android more than two versions older than the phone's. The app targets Android 15 (API 35, `targetSdk` in `app/build.gradle.kts`), so this stays away up to Android 17. Raise it as new Android versions come out.

The app asks only for the camera and the internet, so Play Protect's outright block on sideloaded apps that ask for SMS, notification or accessibility access doesn't apply to it.

Google is moving Android to installing apps only from registered developers (since 30 September 2026 in Brazil, Indonesia, Singapore and Thailand; worldwide from 2027). Registering is done in the [Android Developer Console](https://android.google.com/developerconsole) with the package name `com.omrscanner.app` and the release key's SHA-256 certificate fingerprint, `F6:3C:84:72:26:43:39:46:0D:11:10:12:BD:A5:7B:E9:EC:30:00:88:44:58:F4:E5:1C:40:D8:DA:E9:FD:27:70`.

---

## Project structure

```
app/src/main/java/com/omrscanner/app/
├── OmrApp.kt                 Application: OpenCV init, dependency container, first-run demo exam
├── MainActivity.kt
├── omr/                      ── the OMR engine ──
│   ├── Model.kt              Layout, Mark, MarkCodec, KeyCodec, Grading
│   ├── SheetLayout.kt        geometry of the printed sheet (shared by printing and reading)
│   ├── SheetPdf.kt           printable A4 sheets + preview
│   ├── OmrDetector.kt        corner markers, orientation, tilt
│   ├── OmrReader.kt          perspective correction + bubble reading
│   └── FrameUtils.kt         CameraX frame → OpenCV Mat
├── docs/                     ── document scanner ──
│   ├── Clean.kt              the looks: lighting fix, Clean, Grey, B & W (plain OpenCV, tested on the computer)
│   ├── Orientation.kt        which way up a page's text is
│   ├── PageGeometry.kt       page edges, trim, straighten
│   ├── ImageOps.kt           picture file → finished page on the phone (trim, straighten, look, turn), cache, ID card page
│   ├── PdfWriter.kt          a small PDF writer: JPEG and one-bit pages, page numbers, title
│   ├── PdfLayout.kt          page sizes, qualities, where a page goes on paper
│   └── PdfExporter.kt        a document → PDF, and its size measured
├── data/
│   ├── db/                   Room entities, DAOs, database
│   ├── bank/QuestionBank.kt  remote API + sample bank
│   ├── lecturer/LecturerApi.kt  Lecturer.bd: sign-in, papers, result upload
│   ├── pythagoras/PythagorasApi.kt  Pythagoras: Sync QR link, answer keys, results
│   ├── ExamBundle.kt         grading questions the screens ask
│   ├── ResultSheet.kt        the result sheet's lines: counts, marks, positions, order, pages
│   ├── ResultSheetPdf.kt     the result sheet drawn as A4 PDF pages + preview
│   ├── Repositories.kt       exams, sheets, keys, documents, CSV export
│   ├── FileStore.kt          storage, share, save to Downloads
│   └── AppSettings.kt
└── ui/
    ├── AppRoot.kt            navigation, no tabs: Home → New exam / an exam → its steps; Settings behind the gear
    ├── AppViewModel.kt
    ├── components/Common.kt  the few pieces every screen is built from (screen, card, step, setting row, dialogs…)
    ├── theme/Theme.kt        Lecturer.bd's palette: white cards, warm grey page, one green
    ├── exams/                home, new exam, exam, exam settings, students, answer key, answer sheets, sheet check, analysis, result sheet, Lecturer.bd papers, From Pythagoras
    ├── scan/                 the camera and live detection, the frame over it (ScanFrame.kt), the check before a sheet is saved, the scan sounds (ScanBeep.kt)
    ├── docs/                 documents, a document, a page, trim & straighten, the PDF sheet, ML Kit launcher
    └── settings/             settings
tools/omr_simulation.py       algorithm test bench (Python + OpenCV)
```

## Data and privacy
Everything is stored on the phone: a Room database plus image files under the app's private storage. Nothing leaves the device unless you share or export a file, connect a question-bank server, or send results to Lecturer.bd or Pythagoras (then only each sheet's roll, set code, answers, marks and scan time; never the photos).
