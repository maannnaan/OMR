package com.omrscanner.app.ui.exams

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.CloudDownload
import androidx.compose.material.icons.outlined.DocumentScanner
import androidx.compose.material.icons.outlined.Print
import androidx.compose.material.icons.outlined.Share
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import com.omrscanner.app.data.ExamBundle
import com.omrscanner.app.data.bank.PaperSummary
import com.omrscanner.app.data.db.ExamEntity
import com.omrscanner.app.omr.KeyCodec
import com.omrscanner.app.omr.Layout
import com.omrscanner.app.omr.SheetLayout
import com.omrscanner.app.omr.NO_SET
import com.omrscanner.app.omr.SheetPdf
import com.omrscanner.app.omr.labelsFor
import com.omrscanner.app.omr.layout
import com.omrscanner.app.ui.AppViewModel
import com.omrscanner.app.ui.Routes
import com.omrscanner.app.ui.components.AppCard
import com.omrscanner.app.ui.components.Banner
import com.omrscanner.app.ui.components.Bubble
import com.omrscanner.app.ui.components.ChoiceDialog
import com.omrscanner.app.ui.components.Chip
import com.omrscanner.app.ui.components.ChoiceCard
import com.omrscanner.app.ui.components.ConfirmDialog
import com.omrscanner.app.ui.components.Field
import com.omrscanner.app.ui.components.Hint
import com.omrscanner.app.ui.components.InfoDialog
import com.omrscanner.app.ui.components.Pill
import com.omrscanner.app.ui.components.PrimaryButton
import com.omrscanner.app.ui.components.RowDivider
import com.omrscanner.app.ui.components.Screen
import com.omrscanner.app.ui.components.SecondaryButton
import com.omrscanner.app.ui.components.SectionTitle
import com.omrscanner.app.ui.components.SettingRow
import com.omrscanner.app.ui.components.SwitchRow
import com.omrscanner.app.ui.components.TextDialog
import com.omrscanner.app.ui.components.Tone
import com.omrscanner.app.ui.components.plural
import com.omrscanner.app.ui.scan.KEY_SCANNED
import com.omrscanner.app.ui.scan.KEY_SET
import com.omrscanner.app.ui.scan.questionNumbers
import com.omrscanner.app.ui.theme.Bad
import com.omrscanner.app.ui.theme.Brand
import com.omrscanner.app.ui.theme.FieldLine
import com.omrscanner.app.ui.theme.Ink
import com.omrscanner.app.ui.theme.InsetBg
import com.omrscanner.app.ui.theme.Muted
import com.omrscanner.app.ui.theme.Warn
import com.omrscanner.app.ui.theme.WarnSoft
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext

// ── Step 1: the answer key ──────────────────────────────────

/** The answer key screen; [state]: its place in the back stack's, where the key scanner leaves the set it filled. */
@Composable
fun AnswerKeyScreen(vm: AppViewModel, nav: NavController, id: Long, state: SavedStateHandle? = null) {
    val b = rememberBundle(vm, id) ?: return
    var selected by rememberSaveable { mutableStateOf(b.keyGaps.firstOrNull() ?: b.sets.firstOrNull()) }
    var addSet by remember { mutableStateOf(false) }
    // Taps show at once from here, while they're saved in the background.
    val edits = remember(b.exam.id) { mutableStateMapOf<String, IntArray>() }
    // a key sheet just scanned: its set, shown as it was read, in place of any taps before
    val scanned by (state?.getStateFlow<String?>(KEY_SET, null) ?: remember { MutableStateFlow<String?>(null) }).collectAsStateWithLifecycle()
    LaunchedEffect(scanned) {
        val set = scanned ?: return@LaunchedEffect
        edits.remove(set)
        selected = set
        state?.set<String?>(KEY_SET, null)
    }
    fun keyOf(set: String) = edits[set] ?: b.key(set)
    val cur = selected?.takeIf { it in b.sets } ?: b.sets.firstOrNull()
    val gaps = b.sets.filter { set -> keyOf(set)?.any { it < 0 } ?: true }
    val next = gaps.firstOrNull { it != cur }
    val curDone = cur != null && cur !in gaps
    var fetching by remember { mutableStateOf(false) }

    // Sheets scanned before the key are marked as it's filled in: leaving, say how many it marked.
    fun waitingNow(): Int {
        val any = b.sets.any { set -> keyOf(set)?.any { it >= 0 } == true }
        return b.sheets.count { s -> !any || (keyOf(if (b.exam.setCode) s.setCode else NO_SET)?.none { it >= 0 } ?: false) }
    }
    val waitingAtStart = remember { b.waitingCount }
    val waiting by rememberUpdatedState(waitingNow())
    DisposableEffect(Unit) {
        onDispose { (waitingAtStart - waiting).takeIf { it > 0 }?.let { vm.toast("${plural(it, "sheet")} marked with the new key") } }
    }

    AnswerKeyContent(
        b, cur, cur?.let { keyOf(it) },
        isDone = { it !in gaps },
        bankAvailable = vm.bankAvailable && !b.fromLecturer && !b.fromPythagoras,
        pythagoras = when {
            b.fromLecturer -> null
            fetching -> "Getting the answers…"
            b.fromPythagoras && !b.noKey -> "Get them again from Pythagoras"
            else -> "Get the answers from Pythagoras"
        },
        onPythagoras = {
            if (b.fromPythagoras) { if (!fetching) { fetching = true; vm.getPythagorasAnswers(b) { fetching = false } } }
            else nav.navigate(Routes.pythagorasInto(id))
        },
        doneLabel = if (curDone && next != null) "Next: set $next" else "Done",
        onBack = { nav.popBackStack() },
        onSelect = { selected = it },
        onAnswer = { q, opt ->
            val set = cur ?: return@AnswerKeyContent
            val row = b.keyRows.firstOrNull { it.setCode == set }
            val key = (keyOf(set) ?: KeyCodec.blank(b.n)).copyOf()
            key[q] = if (key[q] == opt) -1 else opt
            edits[set] = key
            vm.saveKey(b.exam.id, set, key, row?.source, edited = row?.source != null)
        },
        onAddSet = { addSet = true },
        onBank = { nav.navigate(Routes.bank(id)) },
        onDone = { if (curDone && next != null) selected = next else nav.popBackStack() },
        // a Pythagoras exam's answers come from the website, a Lecturer.bd exam's with its paper
        onScanKey = if (b.fromPythagoras || b.fromLecturer) null else { { nav.navigate(Routes.scanKey(id)) } },
    )

    if (addSet) {
        val suggestion = ((b.sets.mapNotNull { it.toIntOrNull() }.maxOrNull() ?: 100) + 1).toString()
        TextDialog(
            "Add a set", suggestion, { code -> vm.saveKey(b.exam.id, code, KeyCodec.blank(b.n)); selected = code }, { addSet = false },
            label = "Set code (3 digits)", number = true, note = "The set code printed on that version of the question paper.",
            check = { if (it.length != 3) "Enter 3 digits, like 105" else if (it in b.sets) "Set $it is already there" else null },
        )
    }
}

/**
 * The answer key, set by set: tapped in, read from a sheet filled in with the answers ([onScanKey], null where it
 * isn't offered), copied from a question bank, or brought from Pythagoras ([pythagoras] is that card's title, or
 * null for none). A key read from a sheet has the questions it couldn't read marked. Sheets scanned before it are
 * marked as it comes.
 */
@Composable
fun AnswerKeyContent(
    b: ExamBundle, cur: String?, key: IntArray?, isDone: (String) -> Boolean, bankAvailable: Boolean, doneLabel: String,
    onBack: () -> Unit, onSelect: (String) -> Unit, onAnswer: (q: Int, option: Int) -> Unit, onAddSet: () -> Unit, onBank: () -> Unit, onDone: () -> Unit,
    pythagoras: String? = null, onPythagoras: () -> Unit = {},
    onScanKey: (() -> Unit)? = null,
) {
    val labels = b.layout.optionLabels()
    val answered = key?.count { it >= 0 } ?: 0
    val bubble = if (b.exam.options <= 5) 44.dp else 38.dp
    val gap = if (b.exam.options <= 5) 10.dp else 6.dp
    // read from a sheet: the questions it couldn't read, left empty or filled twice there, to tap in
    val fromSheet = cur != null && b.keyRows.firstOrNull { it.setCode == (if (b.exam.setCode) cur else NO_SET) }?.source == KEY_SCANNED
    val unread = if (fromSheet && key != null) key.indices.filter { key[it] < 0 } else emptyList()

    // An exam from Pythagoras gets its answers from there, so that comes first. On any other exam the
    // answers are tapped in, and getting them from elsewhere is offered after the questions.
    val pyCard: @Composable () -> Unit = {
        ChoiceCard(
            Icons.Outlined.CloudDownload, if (b.fromPythagoras) pythagoras.orEmpty() else "Pythagoras",
            if (b.fromPythagoras) "Exam ${b.exam.pyExamCode}: every set's answers and the marking"
            else "Scan the exam's QR code from the website: every set's answers, the marking and students",
            onPythagoras,
        )
    }
    Screen(title = "Answer key", subtitle = b.exam.title, onBack = onBack, bottom = { PrimaryButton(doneLabel, onDone) }) {
        if (b.waitingCount > 0) item {
            Banner("${plural(b.waitingCount, "scanned sheet")} wait${if (b.waitingCount == 1) "s" else ""} for this key. They're marked as it's filled in.", Tone.NEUTRAL)
        }
        if (pythagoras != null && b.fromPythagoras) item { pyCard() }
        if (b.exam.setCode) item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(b.sets) { set -> Chip(if (isDone(set)) "$set ✓" else set, set == cur, { onSelect(set) }) }
                item { Chip("+ Add set", false, onAddSet) }
            }
        }
        if (cur == null) {
            item { Hint("No sets yet. Add the set code printed on the question paper, then its answers.") }
        } else {
            item {
                Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(if (b.exam.setCode) "Set $cur" else "Answers", fontSize = 18.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
                    if (answered == b.n) Pill("All ${b.n} done", Tone.GOOD) else Text("$answered of ${b.n} done", fontSize = 15.sp, color = Muted)
                }
                when {
                    unread.isNotEmpty() -> Hint(
                        "Read from the sheet you filled in, but for ${if (unread.size == 1) "question" else "questions"} ${questionNumbers(unread)}: " +
                            "tap ${if (unread.size == 1) "its answer" else "their answers"} in.",
                        Modifier.padding(top = 4.dp), color = Warn,
                    )
                    fromSheet -> Hint("Read from the sheet you filled in. Tap an answer to change it.", Modifier.padding(top = 4.dp))
                    else -> Hint("Tap the right answer for each question. Tap it again to clear it.", Modifier.padding(top = 4.dp))
                }
            }
            // ten questions to a card, like the columns on the sheet
            items((0 until b.n).chunked(10)) { group ->
                AppCard {
                    group.forEachIndexed { i, q ->
                        if (i > 0) RowDivider(12.dp)
                        val gapHere = q in unread
                        Row(
                            Modifier.fillMaxWidth().background(if (gapHere) WarnSoft else Color.Transparent).padding(horizontal = 12.dp, vertical = 6.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Text(
                                "${q + 1}", fontSize = 16.sp, fontWeight = if (gapHere) FontWeight.Bold else FontWeight.Medium, color = if (gapHere) Warn else Muted,
                                textAlign = TextAlign.End, modifier = Modifier.width(32.dp).padding(end = 10.dp),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(gap)) {
                                labels.forEachIndexed { j, lab ->
                                    val on = key?.getOrNull(q) == j
                                    Bubble(lab, if (on) Brand else Color.Transparent, if (on) Brand else FieldLine, if (on) Color.White else Ink, bubble) { onAnswer(q, j) }
                                }
                            }
                        }
                    }
                }
            }
        }
        val elsewhere = pythagoras != null && !b.fromPythagoras
        if (elsewhere || bankAvailable || onScanKey != null) item { SectionTitle("Or fill it in from") }
        if (onScanKey != null) item {
            ChoiceCard(
                Icons.Outlined.DocumentScanner, "A sheet you fill in",
                "Fill in one OMR sheet with the right answers${if (b.exam.setCode) " and its set code" else ""}, then scan it",
                onScanKey,
            )
        }
        if (elsewhere) item { pyCard() }
        if (bankAvailable) item { ChoiceCard(Icons.Outlined.CloudDownload, "The question bank", "Copy every set's answers from a question paper", onBank) }
    }
}

// ── Filling the key from a question bank ────────────────────

@Composable
fun BankScreen(vm: AppViewModel, nav: NavController, id: Long) {
    val b = rememberBundle(vm, id) ?: return
    var q by rememberSaveable { mutableStateOf("") }
    var busy by remember { mutableStateOf<String?>(null) }
    val results by produceState<List<PaperSummary>?>(null, q) {
        delay(300)
        value = runCatching { vm.searchBank(q) }.getOrElse { vm.toast(it.message ?: "The question bank can't be reached"); emptyList() }
    }
    Screen(title = "Question bank", subtitle = if (vm.settings.lecturerSignedIn) "Your papers on Lecturer.bd" else "Your question bank", onBack = { nav.popBackStack() }) {
        item { Field(q, { q = it }, "Search by name or code") }
        when (val list = results) {
            null -> item { Box(Modifier.fillMaxWidth().padding(32.dp), contentAlignment = Alignment.Center) { CircularProgressIndicator(color = Brand) } }
            else -> {
                if (list.isEmpty()) item { Hint(if (q.isBlank()) "No papers yet." else "No papers match “$q”.") }
                items(list, key = { it.id }) { p ->
                    val fits = p.questions == b.n && p.options == b.exam.options
                    PaperCard(
                        p,
                        note = if (fits) null else "Has ${p.questions} questions with ${p.options} choices; this exam's sheet has ${b.n} with ${b.exam.options}.",
                        button = when { busy == p.id -> "Copying…"; fits -> "Use these answers"; else -> null },
                    ) {
                        if (busy == null) {
                            busy = p.id
                            vm.fetchPaper(b.exam, p) { n, marked -> busy = null; vm.toast("Copied ${plural(n, "set")} from ${p.code}" + if (marked > 0) " · ${plural(marked, "sheet")} marked" else ""); nav.popBackStack() }
                        }
                    }
                }
            }
        }
    }
}

/** A question paper: its name and code, its size, and one button (or why it can't be used). */
@Composable
fun PaperCard(p: PaperSummary, note: String?, button: String?, onClick: () -> Unit) {
    AppCard(padding = 16.dp) {
        Row(verticalAlignment = Alignment.Top) {
            Text(p.title, fontSize = 17.sp, fontWeight = FontWeight.SemiBold, color = Ink, modifier = Modifier.weight(1f))
            Pill(p.code, Tone.NEUTRAL, Modifier.padding(start = 8.dp))
        }
        Text(
            "${plural(p.questions, "question")} · ${plural(p.options, "choice")} · " + if (p.setCount == 1) "set ${p.firstSet}" else "${p.setCount} sets (${p.firstSet}–${p.lastSet})",
            fontSize = 14.sp, color = Muted, modifier = Modifier.padding(top = 4.dp),
        )
        if (note != null) Text(note, fontSize = 14.sp, color = Bad, modifier = Modifier.padding(top = 8.dp))
        if (button != null) SecondaryButton(button, onClick, Modifier.fillMaxWidth().padding(top = 12.dp), color = Brand)
    }
}

// ── Step 2: the OMR sheets ──────────────────────────────────

/** The OMR sheet as it prints, drawn in the background whenever its layout changes. */
@Composable
fun rememberSheetPreview(layout: Layout, widthPx: Int = 900): ImageBitmap? {
    val image by produceState<ImageBitmap?>(null, layout) {
        value = withContext(Dispatchers.Default) { SheetPdf.preview(layout, widthPx).asImageBitmap() }
    }
    return image
}

/**
 * A page of A4 on a grey tray, with the sheet at its top once it's drawn — as it prints: the sheet is as
 * tall as its questions need, and the rest of the page is blank, below the bottom corner squares.
 */
@Composable
fun SheetPicture(image: ImageBitmap?, widthFraction: Float = 0.78f, description: String = "How the OMR sheet looks") {
    Box(Modifier.fillMaxWidth().clip(RoundedCornerShape(16.dp)).background(InsetBg).padding(vertical = 20.dp), contentAlignment = Alignment.Center) {
        PaperPage(image, description, Modifier.fillMaxWidth(widthFraction))
    }
}

/** A sheet of A4 with a soft shadow, and [image] on it once it's drawn. */
@Composable
fun PaperPage(image: ImageBitmap?, description: String, modifier: Modifier = Modifier) {
    Box(modifier.aspectRatio(SheetLayout.W / SheetLayout.H).shadow(3.dp).background(Color.White)) {
        image?.let { Image(it, contentDescription = description, modifier = Modifier.fillMaxWidth().aspectRatio(it.width.toFloat() / it.height)) }
    }
}

@Composable
fun PrintScreen(vm: AppViewModel, nav: NavController, id: Long) {
    val b = rememberBundle(vm, id) ?: return
    val ctx = LocalContext.current
    PrintContent(
        b, rememberSheetPreview(b.exam.layout()),
        onBack = { nav.popBackStack() },
        onChange = { vm.updateExam(it) },
        onPrint = { vm.printSheets(ctx, b) },
        onShare = { vm.shareSheets(b) },
    )
}

private fun ExamEntity.languageKey() = when (labels) { "BANGLA" -> "bn"; "123" -> "num"; else -> "en" }

@Composable
fun PrintContent(b: ExamBundle, preview: ImageBitmap?, onBack: () -> Unit, onChange: (ExamEntity) -> Unit, onPrint: () -> Unit, onShare: () -> Unit) {
    var dialog by remember { mutableStateOf<String?>(null) }
    val e = b.exam
    val locked = b.sheets.isNotEmpty()
    // a Lecturer.bd paper decides how many questions there are, each with its 4 choices; a Pythagoras exam
    // decides its whole sheet, which the website prints too, so the two stay the same sheet. One started
    // before its answers came had its sheet guessed: until they come or a sheet is scanned, it can be put right.
    val guessed = b.fromPythagoras && b.noKey && b.sheets.isEmpty()
    val byPaper = b.fromLecturer || (b.fromPythagoras && !guessed)
    val byWebsite = b.fromPythagoras && !guessed
    val labels = e.layout().optionLabels()
    fun fits(x: ExamEntity) = SheetLayout.fits(x.layout())

    Screen(
        title = "Print OMR sheets", subtitle = e.title, onBack = onBack,
        bottom = {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                SecondaryButton("Share", onShare, Modifier.weight(1f), icon = Icons.Outlined.Share)
                PrimaryButton("Print", onPrint, Modifier.weight(1.6f), icon = Icons.Outlined.Print)
            }
        },
    ) {
        item { SheetPicture(preview) }
        item {
            val short = SheetLayout(e.layout()).height < SheetLayout.H
            Hint(
                (if (b.openRoll) "One A4 sheet: choose how many copies when printing." else "One A4 sheet for each of the ${plural(b.total, "student")}.") +
                    " Print at 100% size, not “fit to page”." +
                    if (short) " You can cut off the blank paper below the bottom corner squares." else "",
            )
        }
        if (locked) item { Banner("Sheets are already scanned, so the questions, choices, roll, set code and name lines can't change now.", Tone.NEUTRAL) }
        if (!fits(e)) item { Banner("The bubbles on this sheet come out small. Fewer questions or a shorter roll number would make them easier to fill and to scan.") }
        item { SectionTitle("Sheet options") }
        item {
            AppCard {
                SettingRow("Questions", "${e.questions}", if (locked || byPaper) null else { { dialog = "questions" } }, locked = locked || byPaper)
                RowDivider()
                SettingRow("Choices per question", "${e.options} · ${labels.joinToString(" ")}", if (locked || byPaper) null else { { dialog = "options" } }, locked = locked || byPaper)
                RowDivider()
                SettingRow("Language", (if (e.language == "Bangla") "বাংলা" else "English") + " · " + labels.joinToString(" "), { dialog = "language" })
                RowDivider()
                SettingRow("Roll number", if (e.rollDigits > 0) plural(e.rollDigits, "digit") else "None", if (locked || byWebsite) null else { { dialog = "roll" } }, locked = locked || byWebsite)
                RowDivider()
                SwitchRow(
                    "Set code", if (e.setCode) "A 3-digit set code on each sheet" else "Off: everyone has the same paper", e.setCode,
                    { on ->
                        when {
                            on && !fits(e.copy(setCode = true)) -> dialog = "setcode-room"
                            !on && b.keyRows.count { it.answers.split(",").any { a -> a.trim() != "-1" } } > 1 -> dialog = "setcode"
                            else -> onChange(e.copy(setCode = on))
                        }
                    },
                    enabled = !locked && !byWebsite,
                )
                RowDivider()
                // the lines move every bubble below them, so they're fixed once sheets are scanned, like the rest
                SwitchRow("Name and class lines", "For students to write on", e.nameFields, { onChange(e.copy(nameFields = it)) }, enabled = !locked && !byWebsite)
                RowDivider()
                SettingRow("School name", e.institution.ifBlank { "Not set" }, { dialog = "school" })
            }
        }
        if (byWebsite) item { Hint("This sheet comes from the exam on Pythagoras, so the website prints the very same one. Only the language and school name can change here.") }
        else if (byPaper && !locked) item { Hint("The number of questions and choices come from the question paper on Lecturer.bd.") }
    }

    when (dialog) {
        "questions" -> TextDialog(
            "Questions", "${e.questions}", { onChange(e.copy(questions = it.toInt())) }, { dialog = null },
            label = "Number of questions", number = true,
            check = {
                val n = it.toIntOrNull() ?: 0
                when {
                    n !in 1..100 -> "From 1 to 100"
                    !fits(e.copy(questions = n)) -> "At most ${SheetLayout.maxQuestions(e.copy(questions = n).layout())} fit on one sheet with ${plural(e.options, "choice")} each"
                    else -> null
                }
            },
        )
        "options" -> {
            val room = (2..6).filter { fits(e.copy(options = it)) }
            ChoiceDialog(
                "Choices per question", room.map { it to "$it · ${labelsFor(e.labels, it).joinToString(" ")}" }, e.options, { onChange(e.copy(options = it)) }, { dialog = null },
                note = if (room.size < 5) "More choices don't fit on one sheet with ${plural(e.questions, "question")}." else null,
            )
        }
        "language" -> ChoiceDialog(
            "Language",
            listOf("en" to "English · A B C D", "bn" to "বাংলা · ক খ গ ঘ", "num" to "English · 1 2 3 4"),
            e.languageKey(),
            {
                onChange(
                    when (it) {
                        "bn" -> e.copy(language = "Bangla", labels = "BANGLA")
                        "num" -> e.copy(language = "English", labels = "123")
                        else -> e.copy(language = "English", labels = "ABC")
                    },
                )
            },
            { dialog = null },
        )
        "roll" -> {
            val min = maxOf(1, b.total.toString().length, b.students.maxOfOrNull { it.roll.trimStart('0').length } ?: 1)
            val room = (min..8).filter { fits(e.copy(rollDigits = it)) }
            ChoiceDialog(
                "Roll number",
                listOf(0 to "None (I'll match names myself)") + room.map { it to "${plural(it, "digit")} · rolls up to ${"9".repeat(it)}" },
                e.rollDigits, { onChange(e.copy(rollDigits = it)) }, { dialog = null },
                note = if (min <= 8 && room.size < 9 - min) "Longer rolls don't fit on one sheet with ${plural(e.questions, "question")}." else null,
            )
        }
        "setcode" -> ConfirmDialog(
            "Turn off set codes?", "Set ${b.sets.firstOrNull() ?: "101"}'s answers stay as the answer key; the other sets' answers are removed.",
            "Turn off", { onChange(e.copy(setCode = false)) }, { dialog = null },
        )
        "setcode-room" -> InfoDialog(
            "No room for a set code",
            "With ${plural(e.questions, "question")} of ${plural(e.options, "choice")} each, the set-code boxes would make the bubbles too small. Use fewer questions or choices first.",
        ) { dialog = null }
        "school" -> TextDialog("School name", e.institution, { onChange(e.copy(institution = it)) }, { dialog = null }, note = "Printed at the top of the sheet.")
    }
}
