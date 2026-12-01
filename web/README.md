# OMR Scanner — mobile app prototype

An interactive prototype of a mobile app for teachers: design an OMR (bubble) answer sheet, scan a stack of filled sheets with the phone camera, grade them against set-wise answer keys, review the few unclear sheets, and export results. It also includes a CamScanner-style document scanner for papers and ID cards with PDF export.

> **Prototype.** Everything runs in the browser with sample data. Answer keys are real: they come from the Pythagoras website's database (see [Answer keys from Pythagoras](#answer-keys-from-pythagoras)). Camera feeds, bubble reading and the PDF file itself are simulated — see [What is simulated](#what-is-simulated).

## Run it

The pages are plain HTML files, but they load React from a CDN and fetch each other, so open them through a local web server (not by double-clicking):

```bash
# from this folder — any static server works
python3 -m http.server 8000
# or
npx serve .
```

Then open <http://localhost:8000> — `index.html` forwards to `OMR Scanner App.dc.html`. An internet connection is needed the first time (React and Google Fonts load from CDNs).

### Where it lives

This is the `web/` folder of the [OMR](https://github.com/maannnaan/OMR) repository, next to the Android app. Nothing in it is built: the Android app's Gradle build ignores this folder.

To host it on GitHub Pages, note that Pages can only serve a branch's root or its `/docs` folder, not `web/`. Either deploy this folder with a Pages workflow (`actions/upload-pages-artifact` with `path: web`), or copy it to a repository of its own and serve that repository's root.

## Features

**Exams (OMR grading)**
- **Answer sheet builder** — questions (5–100), options per question (2–6), bubble labels (A B C / ক খ গ / 1 2 3), English or Bangla, roll-number grid (0–8 digits), 3-digit set-code grid, name and class fields. Printable preview.
- **Answer key, two ways** — fetch every set's key from the exam saved on Pythagoras, or enter it manually set by set. An exam can hold hundreds of sets; a set picker searches and filters them.
- **Set-wise grading** — each sheet is graded with the key of the set code bubbled on it. A set code the exam doesn't have leaves the sheet ungraded until the teacher picks one. Marks follow the Pythagoras exam, including the deduction per wrong answer.
- **Scanner** — the camera view shows the exact sheet printed for that exam. Finds the 4 corner squares, corrects perspective up to a configurable tilt (default 25°), and turns upside-down sheets upright using the orientation mark.
- **Grading rules** — two bubbles on one question count as wrong (board rule) or go to review. A much lighter, erased mark is ignored. Blank questions score 0.
- **Review** — fix a wrong, repeated or double-filled roll; correct an unreadable set code (suggestions ranked by the digits that were read and by score); tap bubbles to override marks; view the scanned sheet.
- **Insights** — mean, median, high/low, score distribution, and question analysis (hardest first, most common wrong option).
- **Settings** — capture mode, maximum tilt, erased-mark threshold, Pythagoras website address (with a connection test), school name.

**Docs (document scanner)**
- **Scan document** or **Scan ID card** — detects the paper's edges, removes the background and straightens the page. Manual shutter by default, auto-capture optional.
- **ID card mode** — captures the front, then the back, and places both on one page.
- **Page editor** — drag the 4 crop corners, auto-detect again, choose a filter (Original, Enhanced, Grayscale, B & W), rotate.
- **Documents** — rename, add pages, reorder with ‹ ›, reverse, delete.
- **Export PDF** — file name, page size (A4, Letter, Fit), quality, page numbers, page-order preview.

## Answer keys from Pythagoras

When the Pythagoras site generates a question paper with *n* sets (Admin → প্রশ্নপত্র), it saves one exam in MongoDB under its **Exam ID**. That exam holds one answer key per set code (`001`, `002`, …), the marking, and the class. The scanner reads it from the token-protected feed:

```
GET <site>/api/omr/keys?examCode=<Exam ID>&token=<token>
→ { schema: "omr-keys-v1", examCode, title, numQuestions, optionsPerQuestion,
    marksCorrect, marksWrong, sets: [{ setCode: "001", answerKey: [2, 0, 3, …] }],
    className?, students?: [{ roll, name }] }
```

`answerKey[i]` is the 0-based correct option of question *i + 1* on that set's paper.

**To import an exam:** Home → *Import exam from Pythagoras*. Paste the link from the Sync QR (scan the QR with any camera app), or type the Exam ID and token. The Sync QR is on the question-paper page right after generating, as a PDF. For a paper made earlier, use Admin → OMR উত্তর. To link an exam that's already in the app, use its Answer key → *From database* → *Link Pythagoras exam*.

What the import brings in:

- **Sets and keys** — every set code and its key. Codes compare without leading zeros, so `7` and `007` are the same, as in Pythagoras' `lib/omr/codes.ts`.
- **Sheet layout** — question and option counts, plus the 3-digit roll and set-code grids. The layout is locked so it keeps matching the printed paper.
- **Marks** — the score is `correct × marksCorrect − wrong × marksWrong`. A double fill counts as wrong under the board rule. A blank scores 0.
- **Class list** — names only, if the paper was made for a class. Without one, any fully-read roll is accepted and shown by number.

*Re-fetch* pulls the exam again. Use it to pick up a corrected key or to undo edits made in the app. Importing the same Exam ID again updates the existing exam instead of adding a second one. Linking is refused if the exam already has sheets scanned on a layout that doesn't fit the paper.

**Setup:**

- **Website address:** Settings → *Pythagoras website*, e.g. `https://your-site.com` or `http://localhost:3000`. Pasting a sync link fills it in. It is kept in `localStorage`.
- **CORS:** the scanner runs on a different origin, so Pythagoras' `next.config.mjs` sends `Access-Control-Allow-Origin: *` on `/api/omr/keys` only. Restart `next dev` after pulling that change.
- **Mixed content:** a scanner served over `https` (e.g. GitHub Pages) can't fetch from an `http://localhost` site. Use the deployed `https` address there.

Results are **not** uploaded back to Pythagoras (`POST /api/omr/results`). Bubble reading in this prototype is simulated, and uploading would put made-up scores on the public result page. Add the upload once real camera reading is in place.

## Project structure

| File | What it is |
|---|---|
| `OMR Scanner App.dc.html` | The whole app: every screen, plus its state and logic |
| `OMR Sheet.dc.html` | The printable OMR answer sheet; also draws the scanned marks |
| `Doc Page.dc.html` | A scanned document page (4 sample layouts) or an ID-card page, with filters |
| `ID Card.dc.html` | A sample ID card, front or back |
| `Desk Photo.dc.html` | Simulated camera frame: a paper or card on a cluttered desk, warped by a perspective transform |
| `support.js` | The small runtime that renders `.dc.html` files with React |
| `index.html` | Opens the app |
| `uploads/OMR.png` | Reference image of the original OMR sheet |
| `compat.json` | Project metadata from Claude Design (page list); not needed to run |

### How a `.dc.html` file works

Each file has a template inside `<x-dc>…</x-dc>` and a logic class in `<script type="text/x-dc" data-dc-script>`:

- `{{ value }}` inserts a value returned by `renderVals()`. Only plain lookups are allowed, so compute everything in JavaScript.
- `<sc-if value="{{ cond }}">` shows or hides a block; `<sc-for list="{{ items }}" as="item">` repeats one.
- Events are bound with camelCase attributes: `onClick="{{ handler }}"`.
- `<dc-import name="OMR Sheet" questions="{{ n }}">` mounts another `.dc.html` file as a component.
- The class extends `DCLogic` and has React-style `state`, `setState` and lifecycle methods.

## What is simulated

| In the prototype | In a production app |
|---|---|
| Camera frames are generated (sheets and papers at random angles) | Live camera via CameraX / AVFoundation, or `getUserMedia` on the web |
| Corner and edge detection is scripted | OpenCV: threshold → `findContours` → largest 4-point polygon (OMR corner squares or paper edges) |
| Perspective correction is drawn with a CSS `matrix3d` | `getPerspectiveTransform` + `warpPerspective` — the same homography maths, found in `Component.homography()` |
| Bubble reading is generated per sheet | Sample each bubble at its printed position on the flattened sheet and compare fill darkness; the erased-mark rule compares the two darkest marks |
| Sheets are filled in by a simulated class (random answers) | Real students; scanned results posted to Pythagoras' `POST /api/omr/results` |
| "Export PDF" shows a confirmation | PDFKit / iText / jsPDF — one page per image, in the chosen order and page size |

## Credits

Designed and prototyped with Claude. Fonts: Geist, Geist Mono, Hind Siliguri and Caveat (Google Fonts). React 18 loads from unpkg.
